param([switch]$SkipBuild,[switch]$BuildOnly,[ValidateSet('local','team')][string]$Profile='local',[ValidateSet('auto','h2','mysql')][string]$Database='auto',[switch]$SeedDemo)
$ErrorActionPreference='Stop'
$projectRoot=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Set-Location -LiteralPath $projectRoot
if (!$env:JAVA_HOME -or !(Test-Path -LiteralPath "$env:JAVA_HOME\bin\javac.exe")) {
    if (Test-Path -LiteralPath 'C:\Program Files\Java\jdk-17\bin\javac.exe') { $env:JAVA_HOME='C:\Program Files\Java\jdk-17' }
    else { throw 'JDK 17 is required. Set JAVA_HOME to its installation folder.' }
}
$javaExe=Join-Path $env:JAVA_HOME 'bin\java.exe'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
if (!$env:MAVEN_USER_HOME) { $env:MAVEN_USER_HOME=Join-Path $projectRoot '.maven' }
$mavenRepository=if($env:ORDERANDGO_MAVEN_REPO){$env:ORDERANDGO_MAVEN_REPO}else{Join-Path $projectRoot '.maven\repository'}
function Get-JarPath($name){
    if($name -in @('menu-service','payment-service')){return "..\$name\target\$name.jar"}
    return "$name\target\$name-0.1.0.jar"
}
function Get-HealthPath($name){
    if($name -eq 'menu-service'){return '/api/menus'}
    if($name -eq 'payment-service'){return '/api/payments'}
    return '/actuator/health'
}
$modules=[ordered]@{'user-service'=8081;'notification-service'=8083;'order-service'=8080}
if($Profile -eq 'local') { $modules['menu-service']=8082; $modules['payment-service']=8084 }
$previousTossClientKey=$env:TOSS_CLIENT_KEY
$previousTossSecretKey=$env:TOSS_SECRET_KEY
foreach($port in $(if(!$BuildOnly){$modules.Values})) {
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
        throw "Port $port is already in use. Stop this project with stop-local.cmd before rebuilding or restarting."
    }
}
if (!$SkipBuild) {
    try {
        $env:TOSS_CLIENT_KEY=$null
        $env:TOSS_SECRET_KEY=$null
        & (Join-Path $projectRoot '..\mvnw.cmd') -f (Join-Path $projectRoot '..\pom.xml') -P integration -B --no-transfer-progress "-Dmaven.repo.local=$mavenRepository" package
        if ($LASTEXITCODE -ne 0) { throw 'Build or tests failed. Review the Maven output.' }
    } finally {
        $env:TOSS_CLIENT_KEY=$previousTossClientKey
        $env:TOSS_SECRET_KEY=$previousTossSecretKey
    }
}
if ($BuildOnly) { return }
$tossConfigPath=Join-Path $projectRoot '.local\toss-test.json'
$tossClientKey=$previousTossClientKey
$tossSecretKey=$previousTossSecretKey
if(!$tossClientKey -and !$tossSecretKey -and (Test-Path -LiteralPath $tossConfigPath)){
    $protectedClient=$null
    $protectedSecret=$null
    try {
        $tossConfig=Get-Content -LiteralPath $tossConfigPath -Raw | ConvertFrom-Json
        $protectedClient=ConvertTo-SecureString $tossConfig.protectedClientKey
        $protectedSecret=ConvertTo-SecureString $tossConfig.protectedSecretKey
        $tossClientKey=[Net.NetworkCredential]::new('', $protectedClient).Password
        $tossSecretKey=[Net.NetworkCredential]::new('', $protectedSecret).Password
    } catch {
        throw 'Cannot read the saved Toss Payments test keys for this Windows user. Run setup-toss-test.cmd again.'
    } finally {
        if($protectedClient){$protectedClient.Dispose()}
        if($protectedSecret){$protectedSecret.Dispose()}
    }
}
$tossEnabled=[bool]($tossClientKey -or $tossSecretKey)
if($tossEnabled -and ($tossClientKey -cnotmatch '^test_ck_[A-Za-z0-9_-]+\z' -or $tossSecretKey -cnotmatch '^test_sk_[A-Za-z0-9_-]+\z')){
    throw 'Set both Toss Payments individual test keys together (test_ck_... and test_sk_...) or run setup-toss-test.cmd. Live and widget keys are not accepted.'
}
$mysqlConfigPath=Join-Path $projectRoot '.local\mysql.json'
if($Database -eq 'auto'){$Database=if(Test-Path -LiteralPath $mysqlConfigPath){'mysql'}else{'h2'}}
$activeProfiles=$Profile
$mysqlConfig=$null
if($Database -eq 'mysql'){
    if(!(Test-Path -LiteralPath $mysqlConfigPath)){throw 'Run setup-mysql.cmd once before using MySQL.'}
    $mysqlConfig=Get-Content -LiteralPath $mysqlConfigPath -Raw|ConvertFrom-Json
    if($mysqlConfig.schemaVersion -ne 4){throw 'Run setup-mysql.cmd -Upgrade to update the local database schema.'}; $activeProfiles="$Profile,mysql"
}
foreach($entry in $modules.GetEnumerator()) {
    if (Get-NetTCPConnection -State Listen -LocalPort $entry.Value -ErrorAction SilentlyContinue) {
        throw "Port $($entry.Value) is already in use. Run stop-local.cmd if this project is already running."
    }
    $jar=[IO.Path]::GetFullPath((Join-Path $projectRoot (Get-JarPath $entry.Key)))
    if (!(Test-Path -LiteralPath $jar)) { throw "Missing $jar. Start without -SkipBuild first." }
}
$logDir=Join-Path $projectRoot '.logs'
$previousStaffKey=$env:STAFF_ACCESS_KEY
$useLocalStaffKey=[string]::IsNullOrWhiteSpace($previousStaffKey)
$staffKey=$previousStaffKey
if($useLocalStaffKey){
    $staffKeyFile=Join-Path $projectRoot '.local\staff-key'
    if(Test-Path -LiteralPath $staffKeyFile){
        try {
            $secret=ConvertTo-SecureString ((Get-Content -LiteralPath $staffKeyFile -Raw).Trim())
            $staffKey=[Net.NetworkCredential]::new('', $secret).Password
        } catch {
            throw 'Cannot read the saved staff code for this Windows user. Set STAFF_ACCESS_KEY to use a different code.'
        }
    } else {
        $staffKey=[Guid]::NewGuid().ToString('N')
        New-Item -ItemType Directory -Path (Split-Path $staffKeyFile) -Force | Out-Null
        ConvertTo-SecureString $staffKey -AsPlainText -Force |
            ConvertFrom-SecureString |
            Set-Content -LiteralPath $staffKeyFile -Encoding ASCII
    }
}
if($staffKey -cnotmatch '^[!-~]{10,128}$'){
    throw 'STAFF_ACCESS_KEY must contain 10 to 128 printable ASCII characters with no spaces.'
}
New-Item -ItemType Directory -Path $logDir -Force | Out-Null
$started=@()
$previousMysqlEnv=@{}
foreach($name in @('MYSQL_HOST','MYSQL_PORT','MYSQL_USERNAME','MYSQL_PASSWORD')){$previousMysqlEnv[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
try {
    if($mysqlConfig){
        $env:MYSQL_HOST=$mysqlConfig.host;$env:MYSQL_PORT=[string]$mysqlConfig.port;$env:MYSQL_USERNAME=$mysqlConfig.username
        $mysqlSecret=ConvertTo-SecureString $mysqlConfig.protectedPassword
        $mysqlPointer=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($mysqlSecret)
        try{$env:MYSQL_PASSWORD=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($mysqlPointer)}finally{[Runtime.InteropServices.Marshal]::ZeroFreeBSTR($mysqlPointer)}
    }
    foreach($entry in $modules.GetEnumerator()) {
        $name=$entry.Key
        $jar=[IO.Path]::GetFullPath((Join-Path $projectRoot (Get-JarPath $name)))
        if($name -eq 'order-service'){$env:STAFF_ACCESS_KEY=$staffKey}
        $env:TOSS_CLIENT_KEY=if($name -eq 'order-service'){$tossClientKey}else{$null}
        $env:TOSS_SECRET_KEY=if($name -eq 'payment-service'){$tossSecretKey}else{$null}
        try {
            $previousRequireMenuKey=$env:REQUIRE_MENU_KEY
            if($name -eq 'menu-service'){$env:REQUIRE_MENU_KEY='true'}
            $proc=Start-Process -FilePath $javaExe -ArgumentList @('-jar',('"'+$jar+'"'),"--spring.profiles.active=$activeProfiles","--server.port=$($entry.Value)","--server.address=127.0.0.1") -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logDir "$name.log") -RedirectStandardError (Join-Path $logDir "$name.err.log")
        } finally {
            $env:REQUIRE_MENU_KEY=$previousRequireMenuKey
            if($name -eq 'order-service'){$env:STAFF_ACCESS_KEY=$previousStaffKey}
            $env:TOSS_CLIENT_KEY=$previousTossClientKey
            $env:TOSS_SECRET_KEY=$previousTossSecretKey
        }
        $started+=@{id=$proc.Id;name=$name;jar=(Get-JarPath $name);started=$proc.StartTime.ToUniversalTime().ToString('o');startedTicks=$proc.StartTime.ToUniversalTime().Ticks.ToString()}
        $started | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $logDir 'processes.json') -Encoding UTF8
    }
    $ready=$false
    for($attempt=0;$attempt -lt 90;$attempt++) {
        $allHealthy=$true
        foreach($entry in $modules.GetEnumerator()) {
            try { $health=Invoke-RestMethod -Uri "http://127.0.0.1:$($entry.Value)$(Get-HealthPath $entry.Key)" -TimeoutSec 2; if($entry.Key -notin @('menu-service','payment-service') -and $health.status -ne 'UP'){$allHealthy=$false} }
            catch { $allHealthy=$false }
        }
        if($allHealthy){$ready=$true;break}
        foreach($item in $started) { if(!(Get-Process -Id $item.id -ErrorAction SilentlyContinue)){throw "$($item.name) stopped. See .logs/$($item.name).log"} }
        Start-Sleep -Milliseconds 500
    }
    if(!$ready){throw 'Services did not become healthy. Check the .logs folder.'}
    if($SeedDemo -and $Profile -eq 'local'){& (Join-Path $PSScriptRoot 'seed-demo-menu.ps1')}
    Write-Host ''
    Write-Host 'ORDER & GO is ready: http://localhost:8080' -ForegroundColor Green
    Write-Host "Database: $Database"
    if($tossEnabled){Write-Host 'Toss Payments: test mode only.'}
    Write-Host 'Pickup staff: http://localhost:8080/pickup.html'
    Write-Host 'Staff login ID: admin'
    if($useLocalStaffKey){Write-Host "Local staff code: $staffKey"}
    Write-Host 'Stop all project services with stop-local.cmd.'
} catch {
    foreach($item in $started) {
        $proc=Get-Process -Id $item.id -ErrorAction SilentlyContinue
        if($proc -and $proc.StartTime.ToUniversalTime().ToString('o') -eq $item.started) { Stop-Process -Id $item.id }
    }
    throw
} finally {
    foreach($name in $previousMysqlEnv.Keys){[Environment]::SetEnvironmentVariable($name,$previousMysqlEnv[$name],'Process')}
}
