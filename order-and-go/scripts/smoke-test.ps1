# Starts isolated services with in-memory databases; leaves the normal app data intact.
$ErrorActionPreference='Stop'
$projectRoot=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$testLogs=Join-Path $projectRoot '.logs\smoke-test'
New-Item -ItemType Directory -Path $testLogs -Force | Out-Null
$javaExe=if($env:JAVA_HOME){Join-Path $env:JAVA_HOME 'bin\java.exe'}else{'C:\Program Files\Java\jdk-17\bin\java.exe'}
$modules=[ordered]@{'user-service'=19081;'notification-service'=19083;'menu-service'=19082;'payment-service'=19084;'order-service'=19080}
$processes=@()
$checks=0
$internalKey=if($env:INTERNAL_API_KEY){$env:INTERNAL_API_KEY}else{'local-orderandgo-only'}
$menuHeaders=@{'X-Internal-Key'=$internalKey}
function Assert-That($condition,[string]$message){if(!$condition){throw "FAILED: $message"};$script:checks++;Write-Host "PASS $message"}
function Request(
    [string]$path,
    [string]$method='GET',
    $body=$null,
    $headers=@{},
    [Microsoft.PowerShell.Commands.WebRequestSession]$session=$null
){
    $parameters=@{Uri="http://127.0.0.1:19080/shop/api$path";Method=$method;Headers=$headers;ContentType='application/json';TimeoutSec=15}
    if($null -ne $body){$parameters.Body=[Text.Encoding]::UTF8.GetBytes(($body|ConvertTo-Json -Depth 10 -Compress))}
    if($null -ne $session){$parameters.WebSession=$session}
    Invoke-RestMethod @parameters
}
function Expect-Status([scriptblock]$action,[int]$expected,[string]$message){
    $actual=0
    try{& $action | Out-Null}catch{if($_.Exception.Response){$actual=[int]$_.Exception.Response.StatusCode}else{throw}}
    Assert-That ($actual -eq $expected) "$message (HTTP $expected)"
}
try{
    foreach($entry in $modules.GetEnumerator()){
        if(Get-NetTCPConnection -LocalPort $entry.Value -State Listen -ErrorAction SilentlyContinue){throw "Test port $($entry.Value) in use"}
        $jar=if($entry.Key -in @('menu-service','payment-service')){Join-Path $projectRoot "..\$($entry.Key)\target\$($entry.Key).jar"}else{Join-Path $projectRoot "$($entry.Key)\target\$($entry.Key)-0.1.0.jar"}
        $arguments=@('-jar',('"'+$jar+'"'),"--server.port=$($entry.Value)",'--spring.datasource.url=jdbc:h2:mem:smoke;MODE=MySQL;DB_CLOSE_DELAY=-1','--spring.profiles.active=local')
        if($entry.Key -eq 'order-service'){$arguments+=@('--services.user.url=http://127.0.0.1:19081','--services.notification.url=http://127.0.0.1:19083','--services.menu.url=http://127.0.0.1:19082','--services.payment.url=http://127.0.0.1:19084','--app.staff-key=smoke-test-fixture-key','--app.toss-client-key=test_ck_smoke_fixture')}
        if($entry.Key -eq 'menu-service'){$arguments+='--app.require-menu-key=true'}
        $processes+=Start-Process -FilePath $javaExe -ArgumentList $arguments -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $testLogs "$($entry.Key).log") -RedirectStandardError (Join-Path $testLogs "$($entry.Key).err.log")
    }
    $ready=$false
    for($attempt=0;$attempt -lt 80;$attempt++){
        $healthy=$true
        foreach($entry in $modules.GetEnumerator()){$path=if($entry.Key -eq 'menu-service'){'/api/menus'}elseif($entry.Key -eq 'payment-service'){'/api/payments'}else{'/actuator/health'};try{Invoke-RestMethod "http://127.0.0.1:$($entry.Value)$path" -TimeoutSec 1|Out-Null}catch{$healthy=$false}}
        if($healthy){$ready=$true;break};Start-Sleep -Milliseconds 500
    }
    if(!$ready){throw 'Test services failed to start; see .logs/smoke-test.'}
    & (Join-Path $PSScriptRoot 'seed-demo-menu.ps1') -Port 19082
    Expect-Status {Request '/auth/register' 'POST' @{email='weak@example.test';password='password123';name='Tester';address='Seoul Jung-gu 110'}} 400 'weak registration password rejected by server'
    Expect-Status {Request '/auth/register' 'POST' @{email='noaddress@example.test';password='Test-password-123!';name='Tester';address=' '}} 400 'blank address rejected by server'
    $registered=Request '/auth/register' 'POST' @{email='first@example.test';password='Test-password-123!';name='First User';address='Seoul Jung-gu 110';addressDetail='101'}
    Assert-That ($null -ne $registered.accessToken) 'registration through gateway'
    $loggedIn=Request '/auth/login' 'POST' @{email='FIRST@example.test';password='Test-password-123!'}
    $auth=@{Authorization="Bearer $($loggedIn.accessToken)"}
    Assert-That ((Request '/auth/me' 'GET' $null $auth).id -eq $registered.user.id) 'login and current user'
    Expect-Status {Request '/orders'} 401 'anonymous orders rejected'
    Expect-Status {Request '/auth/login' 'POST' @{email='first@example.test';password='wrong'}} 401 'wrong password rejected'
    $before=Request '/menus'
    $demoMenus = Get-Content -LiteralPath (Join-Path $PSScriptRoot '../docs/demo-menu.json') -Raw -Encoding UTF8 | ConvertFrom-Json
    Assert-That (@($before).Count -eq @($demoMenus).Count) 'full demo menu initialized before accepting requests'
    $initialStock=($before|Where-Object id -eq '1').stock
    $orderHeaders=$auth.Clone();$orderHeaders['Idempotency-Key']='smoke-success-001'
    $body=@{items=@(@{menuId='1';quantity=2});paymentMethod='CARD'}
    $paid=Request '/orders' 'POST' $body $orderHeaders
    Assert-That ($paid.status -eq 'CONFIRMED' -and $paid.total -eq 7000) 'payment success confirms server-priced order'
    Assert-That (((Request '/menus')|Where-Object id -eq '1').stock -eq $initialStock-2) 'stock deducted once'
    $duplicate=Request '/orders' 'POST' $body $orderHeaders
    Assert-That ($duplicate.id -eq $paid.id -and ((Request '/menus')|Where-Object id -eq '1').stock -eq $initialStock-2) 'duplicate order key does not double charge or deduct'
    $different=@{items=@(@{menuId='1';quantity=3});paymentMethod='CARD'}
    Expect-Status {Request '/orders' 'POST' $different $orderHeaders} 409 'reused key with different payload rejected'
    $orderHeaders['Idempotency-Key']='smoke-decline-001'
    $declined=Request '/orders' 'POST' @{items=@(@{menuId='1';quantity=1});paymentMethod='TEST_DECLINE'} $orderHeaders
    Assert-That ($declined.status -eq 'CANCELLED') 'payment failure cancels order'
    Assert-That (((Request '/menus')|Where-Object id -eq '1').stock -eq $initialStock-2) 'failed payment restores inventory'
    $orderHeaders['Idempotency-Key']='smoke-shortage-001'
    $short=Request '/orders' 'POST' @{items=@(@{menuId='6';quantity=20});paymentMethod='CARD'} $orderHeaders
    Assert-That ($short.status -eq 'CANCELLED' -and ((Request '/menus')|Where-Object id -eq '6').stock -eq 10) 'insufficient stock cancels without changing stock'
    Assert-That ((Invoke-RestMethod "http://127.0.0.1:19084/api/payments/$($paid.id)").status -eq 'SUCCEEDED') 'Gyua payment success persisted'
    Assert-That ((Invoke-RestMethod "http://127.0.0.1:19084/api/payments/$($declined.id)").status -eq 'FAILED') 'Gyua payment failure persisted'
    Assert-That ((Invoke-RestMethod "http://127.0.0.1:19082/api/stock/reservations/$($declined.id)" -Headers $menuHeaders).status -eq 'RELEASED') 'Gyua reservation released'
    Invoke-RestMethod "http://127.0.0.1:19082/api/stock/reservations/$($declined.id)/release" -Method Post -Headers $menuHeaders|Out-Null
    Assert-That (((Request '/menus')|Where-Object id -eq '1').stock -eq $initialStock-2) 'repeated release does not increase stock twice'
    Expect-Status {Invoke-RestMethod "http://127.0.0.1:19084/api/payments/$($short.id)"} 404 'shortage never creates payment'
    $notifications=Request '/notifications' 'GET' $null $auth
    Assert-That ($notifications.Count -eq 3) "final order notifications delivered (count=$($notifications.Count))"
    Request "/notifications/$($notifications[0].id)/read" 'PATCH' $null $auth | Out-Null
    $afterRead=Request '/notifications' 'GET' $null $auth
    Assert-That (@($afterRead|Where-Object {$_.read -eq $true}).Count -eq 1) 'notification read state saved'
    $other=Request '/auth/register' 'POST' @{email='second@example.test';password='Test-password-123!';name='Other User';address='Seoul Jung-gu 110'}
    $otherAuth=@{Authorization="Bearer $($other.accessToken)"}
    Expect-Status {Request "/orders/$($paid.id)" 'GET' $null $otherAuth} 404 'another user cannot read order'
    Expect-Status {Request "/notifications/$($notifications[0].id)/read" 'PATCH' $null $otherAuth} 404 'another user cannot mark notification read'
    $staffEmail='admin@orderandgo.local'
    $staffId='admin'
    $staffFixtureCode='smoke-test-fixture-key'
    $staffSession=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Expect-Status {Request '/auth/register' 'POST' @{email=$staffEmail;password='Test-password-123!';name='Tester';address='Seoul Jung-gu 110'}} 409 'staff email is reserved for admin login'
    Expect-Status {Request '/auth/login' 'POST' @{email=$staffEmail;password='wrong-password'}} 401 'admin login rejects an incorrect code'
    Expect-Status {Request '/auth/login' 'POST' @{email=$staffId;password='wrong-password'}} 401 'admin ID still requires the correct password'
    Expect-Status {Request '/auth/login' 'POST' @{email='other-id';password=$staffFixtureCode}} 400 'customer login still validates the email'
    Expect-Status {Request '/staff/session'} 403 'anonymous request does not have a staff session'
    Expect-Status {Request '/staff/orders' 'GET' $null @{'X-Staff-Key'=$staffFixtureCode}} 403 'staff code header does not replace login'
    $admin=Request '/auth/login' 'POST' @{email=$staffId;password=$staffFixtureCode} -session $staffSession
    Assert-That ($admin.staff -eq $true -and $null -eq $admin.accessToken) 'admin login identifies the staff account without a customer token'
    $staffCookies=$staffSession.Cookies.GetCookies([Uri]'http://127.0.0.1:19080/shop/api/staff/orders')
    Assert-That (@($staffCookies | Where-Object HttpOnly).Count -gt 0) 'admin login sets an HttpOnly session cookie'
    Assert-That ((Request '/staff/session' -session $staffSession).staff -eq $true) 'admin cookie authenticates the staff session'
    $menuRegistration=@{name='Smoke Tea';category='NON_COFFEE';price=4100;stock=5;description='A fresh introduction for the smoke fixture.'}
    Expect-Status {Request '/staff/menus' 'POST' $menuRegistration $auth} 403 'customer cannot register menu'
    Expect-Status {Request '/staff/orders/history' 'GET' $null $auth} 403 'customer cannot read full order history'
    $newMenu=Request '/staff/menus' 'POST' $menuRegistration -session $staffSession
    $staffMenus=Request '/staff/menus' -session $staffSession
    Assert-That (@($staffMenus|Where-Object {$_.id -eq $newMenu.id -and $_.stock -eq 5}).Count -eq 1) 'new menu appears in staff inventory'
    Assert-That (@((Request '/menus')|Where-Object {$_.id -eq $newMenu.id -and $_.category -eq 'NON_COFFEE'}).Count -eq 1) 'new menu appears in the customer category'
    Assert-That (@((Request '/menus')|Where-Object {$_.id -eq $newMenu.id -and $_.description -eq $menuRegistration.description}).Count -eq 1) 'menu introduction persists and reaches customer'
    $stockPath="/staff/menus/$($newMenu.id)/stock"
    Expect-Status {Request $stockPath 'PATCH' @{stock=7;expectedStock=5} $auth} 403 'customer cannot change stock'
    Assert-That ((Request $stockPath 'PATCH' @{stock=7;expectedStock=5} -session $staffSession).stock -eq 7) 'staff updates available stock'
    Expect-Status {Request $stockPath 'PATCH' @{stock=4;expectedStock=5} -session $staffSession} 409 'stale stock count does not overwrite current stock'
    $archivePath="/staff/menus/$($newMenu.id)"
    Expect-Status {Request $archivePath 'DELETE' $null $auth} 403 'customer cannot remove a menu'
    Request $archivePath 'DELETE' -session $staffSession | Out-Null
    Assert-That (@((Request '/menus')|Where-Object {$_.id -eq $newMenu.id}).Count -eq 0) 'archived menu disappears from the customer menu'
    Assert-That (@((Request '/staff/menus' -session $staffSession)|Where-Object {$_.id -eq $newMenu.id -and !$_.active -and $_.stock -eq 7}).Count -eq 1) 'archived menu retains inventory in staff records'
    $pickup="/staff/orders/$($paid.id)/pickup"
    Expect-Status {Request '/staff/orders' 'GET' $null $otherAuth} 403 'customer token does not grant staff access'
    Expect-Status {Request $pickup 'PATCH' @{status='PREPARING'} $auth} 403 'customer cannot modify pickup status'
    $queue=Request '/staff/orders' -session $staffSession
    Assert-That (@($queue).Count -eq 1 -and $queue[0].id -eq $paid.id) 'staff sees the paid order only'
    Expect-Status {Request "/staff/orders/$($declined.id)/pickup" 'PATCH' @{status='PREPARING'} -session $staffSession} 409 'cancelled orders cannot enter pickup'
    Expect-Status {Request $pickup 'PATCH' @{status='READY_FOR_PICKUP'} -session $staffSession} 409 'staff cannot skip preparation'
    Assert-That ((Request $pickup 'PATCH' @{status='PREPARING'} -session $staffSession).status -eq 'PREPARING') 'staff starts preparing an order'
    Assert-That ((Request $pickup 'PATCH' @{status='READY_FOR_PICKUP'} -session $staffSession).status -eq 'READY_FOR_PICKUP') 'staff marks order ready'
    Request $pickup 'PATCH' @{status='READY_FOR_PICKUP'} -session $staffSession | Out-Null
    $updatedNotices=Request '/notifications' 'GET' $null $auth
    Assert-That ($updatedNotices.Count -eq 4 -and $updatedNotices[0].orderId -eq $paid.id -and !$updatedNotices[0].read) 'owner receives one new unread pickup alert'
    $otherNotices=Request '/notifications' 'GET' $null $otherAuth
    Assert-That ($otherNotices.Count -eq 0) 'pickup alert stays private to the order owner'
    Assert-That ((Request "/orders/$($paid.id)" 'GET' $null $auth).status -eq 'READY_FOR_PICKUP') 'customer sees pickup readiness'
    Assert-That ((Request $pickup 'PATCH' @{status='PICKED_UP'} -session $staffSession).status -eq 'PICKED_UP') 'staff records collection'
    $remainingQueue=Request '/staff/orders' -session $staffSession
    Assert-That ($remainingQueue.Count -eq 0) 'collected orders leave the active queue'
    $history=Request '/staff/orders/history' -session $staffSession
    Assert-That (@($history|Where-Object {$_.id -eq $paid.id -and $_.status -eq 'PICKED_UP'}).Count -eq 1 -and
        @($history|Where-Object {$_.id -eq $declined.id -and $_.status -eq 'CANCELLED'}).Count -eq 1) 'staff history includes collected and cancelled orders'
    Request '/staff/session' 'DELETE' -session $staffSession | Out-Null
    Expect-Status {Request '/staff/orders' -session $staffSession} 403 'staff logout invalidates pickup access'
    Assert-That ((Request '/config').tossClientKey -eq 'test_ck_smoke_fixture') 'only the sandbox client key is exposed'
    $orderHeaders['Idempotency-Key']='smoke-toss-001'
    $toss=Request '/orders' 'POST' @{items=@(@{menuId='1';quantity=1});paymentMethod='TOSS_TEST'} $orderHeaders
    Assert-That ($toss.status -eq 'AWAITING_TOSS' -and $toss.total -eq 3500) 'Toss checkout starts with the server price'
    Assert-That (((Request '/menus')|Where-Object id -eq '1').stock -eq $initialStock-3) 'stock is reserved during Toss checkout'
    Expect-Status {Invoke-RestMethod "http://127.0.0.1:19084/api/payments/$($toss.id)"} 404 'Toss checkout cannot use the simulated approval'
    $confirm="/orders/$($toss.id)/toss/confirm"
    $cancel="/orders/$($toss.id)/toss/cancel"
    Expect-Status {Request $confirm 'POST' @{amount=1;paymentKey='fixture'} $auth} 409 'Toss confirmation rejects an altered amount'
    Expect-Status {Request $cancel 'POST' $null $otherAuth} 404 'another member cannot cancel a Toss checkout'
    Assert-That ((Request $cancel 'POST' $null $auth).status -eq 'CANCELLED') 'customer can close an unpaid Toss checkout'
    Assert-That (((Request '/menus')|Where-Object id -eq '1').stock -eq $initialStock-2) 'closing Toss checkout restores inventory'
    Expect-Status {Invoke-RestMethod 'http://127.0.0.1:19083/internal/notifications?userId=unknown'} 403 'internal API requires service key'
    $orderHeaders['Idempotency-Key']='smoke-invalid-001'
    Expect-Status {Request '/orders' 'POST' @{items=@(@{menuId='1';quantity=0});paymentMethod='CARD'} $orderHeaders} 400 'invalid quantity rejected'
    Request '/auth/session' 'DELETE' $null $auth | Out-Null
    Expect-Status {Request '/auth/me' 'GET' $null $auth} 401 'logout revokes token'
    Write-Host "$checks integration checks passed." -ForegroundColor Green
}finally{
    foreach($proc in $processes){if(!$proc.HasExited){Stop-Process -Id $proc.Id -ErrorAction SilentlyContinue}}
}
