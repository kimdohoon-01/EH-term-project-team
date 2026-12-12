'use strict';
const $ = id => document.getElementById(id);
const state = {menus:[],cart:new Map(),category:'ALL',tab:'menu',user:null,token:sessionStorage.getItem('og-token'),register:false,busy:false,tossClientKey:null,demoPayment:false};
const money = value => Number(value).toLocaleString('ko-KR');
const date = value => new Date(value).toLocaleString('ko-KR',{month:'long',day:'numeric',hour:'2-digit',minute:'2-digit'});
const node = (tag,cls,text) => {const e=document.createElement(tag);if(cls)e.className=cls;if(text!==undefined)e.textContent=text;return e;};
const action = (text,cls,fn) => {const b=node('button',cls,text);b.type='button';b.addEventListener('click',fn);return b;};
let toastTimer;
function toast(text){$('toast').textContent=text;$('toast').hidden=false;clearTimeout(toastTimer);toastTimer=setTimeout(()=>$('toast').hidden=true,4000);}
async function api(path,options={}) {
  const response=await fetch('/shop/api'+path,{cache:'no-store',...options,headers:{'Content-Type':'application/json',...(state.token?{Authorization:'Bearer '+state.token}:{}),...options.headers}});
  const body=await response.json().catch(()=>({message:'응답을 읽을 수 없습니다.'}));
  if(!response.ok){const error=new Error(body.message||'요청을 처리할 수 없습니다.');error.status=response.status;throw error;}
  return body;
}

let tossSdk;
let tossReturn = readTossReturn();
const tossOrderPath = id => '/orders/' + encodeURIComponent(id);

function readTossReturn() {
  const page = new URL(window.location.href);
  const type = page.searchParams.get('toss');
  if (type === null) return null;

  const id = page.searchParams.get(type === 'fail' ? 'checkoutId' : 'orderId');
  const paymentKey = page.searchParams.get('paymentKey');
  const rawAmount = page.searchParams.get('amount');
  const amount = Number(rawAmount);
  page.search = '';
  history.replaceState(history.state, '', page);

  if (!id || !/^[a-zA-Z0-9_=-]{6,64}$/.test(id)) return {type:'invalid'};
  if (type === 'fail') return {type, id};
  if (type === 'success' && paymentKey && paymentKey.length <= 200 && rawAmount &&
      /^\d+$/.test(rawAmount) && Number.isSafeInteger(amount) && amount > 0) {
    return {type, id, paymentKey, amount};
  }
  return {type:'invalid'};
}

function loadTossSdk() {
  if (typeof window.TossPayments === 'function') return Promise.resolve(window.TossPayments);
  if (!tossSdk) {
    tossSdk = new Promise((resolve, reject) => {
      const script = document.createElement('script');
      script.src = 'https://js.tosspayments.com/v2/standard';
      script.async = true;
      const timer = setTimeout(fail, 10000);

      function fail() {
        clearTimeout(timer);
        script.remove();
        reject(new Error('결제창을 불러오지 못했어요. 인터넷 연결을 확인해 주세요.'));
      }

      script.addEventListener('error', fail, {once:true});
      script.addEventListener('load', () => {
        if (typeof window.TossPayments !== 'function') return fail();
        clearTimeout(timer);
        resolve(window.TossPayments);
      }, {once:true});
      document.head.append(script);
    }).catch(error => {
      tossSdk = undefined;
      throw error;
    });
  }
  return tossSdk;
}

async function openTossCheckout(order) {
  const key = state.tossClientKey;
  const customerKey = state.user?.id;
  if (!key || !customerKey || !Number.isSafeInteger(order.total) || order.total <= 0) {
    throw new Error('결제를 시작할 수 없어요.');
  }
  const TossPayments = await loadTossSdk();
  const successUrl = new URL('/?toss=success', window.location.origin);
  const failUrl = new URL('/?toss=fail', window.location.origin);
  failUrl.searchParams.set('checkoutId', order.id);
  try {
    await TossPayments(key).payment({customerKey}).requestPayment({
      method:'CARD',
      amount:{currency:'KRW', value:order.total},
      orderId:order.id,
      orderName:'오더앤고 주문',
      successUrl:successUrl.href,
      failUrl:failUrl.href,
      windowTarget:'self'
    });
  } catch {
    throw new Error('결제창을 열지 못했어요. 주문 내역에서 다시 열 수 있어요.');
  }
}

function showPaymentNotice(message) {
  const notice = $('payment-notice');
  notice.textContent = message;
  notice.hidden = !message;
}

async function confirmTossReturn() {
  if (!tossReturn || state.busy) return;
  showTab('orders');
  if (tossReturn.type === 'invalid') {
    tossReturn = null;
    showPaymentNotice('결제 결과를 읽지 못했어요. 주문 상태를 확인해 주세요.');
    return;
  }
  if (!state.user) {
    showPaymentNotice('결제 결과를 확인하려면 주문한 계정으로 로그인해 주세요.');
    openAuth();
    return;
  }

  const result = tossReturn;
  state.busy = true;
  $('retry-toss-result').hidden = true;
  showPaymentNotice('결제 결과를 확인하고 있어요.');
  try {
    const confirming = result.type === 'success';
    const order = await api(tossOrderPath(result.id) + (confirming ? '/toss/confirm' : '/toss/cancel'), {
      method:'POST',
      ...(confirming ? {body:JSON.stringify({paymentKey:result.paymentKey, amount:result.amount})} : {})
    });
    tossReturn = null;
    showPaymentNotice(order.message);
  } catch (error) {
    if (error.status === 401) {
      showPaymentNotice('세션이 만료됐어요. 주문한 계정으로 로그인해 주세요.');
      openAuth();
    } else if (!error.status || error.status >= 500 || error.status === 429) {
      showPaymentNotice('결제 결과를 확인 중이에요. 새 주문을 만들기 전에 다시 확인해 주세요.');
      $('retry-toss-result').hidden = false;
    } else {
      tossReturn = null;
      showPaymentNotice(error.message);
    }
  } finally {
    state.busy = false;
    await refreshOrderScreen();
  }
}

async function updateTossOrder(id, cancel) {
  if (!state.user || state.busy) return;
  state.busy = true;
  showPaymentNotice(cancel ? '결제를 취소하고 있어요.' : '결제창을 열고 있어요.');
  try {
    const path = tossOrderPath(id);
    const order = cancel
      ? await api(path + '/toss/cancel', {method:'POST'})
      : await api(path);
    if (!cancel && order.status === 'AWAITING_TOSS') await openTossCheckout(order);
    else showPaymentNotice(order.message);
  } catch (error) {
    showPaymentNotice(error.message);
  } finally {
    state.busy = false;
    await refreshOrderScreen();
  }
}

async function refreshOrderScreen() {
  renderCart();
  await Promise.allSettled([loadPrivate(), loadMenus()]);
}
const menuPresentation = new Map([
  ['아메리카노', {photo:'americano', category:'COFFEE'}],
  ['카페라떼', {photo:'cafe-latte', category:'COFFEE'}],
  ['바닐라라떼', {photo:'vanilla-latte', category:'COFFEE'}],
  ['말차라떼', {photo:'matcha-latte', category:'NON_COFFEE'}],
  ['레몬에이드', {photo:'lemon-ade', category:'NON_COFFEE'}],
  ['초코쿠키', {photo:'choco-cookie', category:'DESSERT'}],
  ['콜드브루', {photo:'cold-brew', category:'COFFEE'}],
  ['카라멜마키아토', {photo:'caramel-macchiato', category:'COFFEE'}],
  ['초콜릿라떼', {photo:'chocolate-latte', category:'NON_COFFEE'}],
  ['딸기라떼', {photo:'strawberry-latte', category:'NON_COFFEE'}],
  ['버터크루아상', {photo:'butter-croissant', category:'DESSERT'}],
  ['바스크치즈케이크', {photo:'basque-cheesecake', category:'DESSERT'}]
]);

function presentationFor(menu) {
  // Database IDs depend on registration order. Match the menu name across local databases.
  return menuPresentation.get(menu.name.normalize('NFC').replace(/\s+/g, ''));
}

function menuImage(menu, photo) {
  const box = node('div', 'menu-art');
  const placeholder = node('span', 'menu-image-placeholder', '사진 준비 중');

  if (photo) {
    const image = node('img', 'menu-photo');
    image.alt = '';
    image.loading = 'lazy';
    image.decoding = 'async';
    image.width = 720;
    image.height = 480;
    image.addEventListener('error', () => image.replaceWith(placeholder), {once:true});
    image.src = '/menu-photos/' + photo + '.jpg';
    box.append(image);
  } else {
    box.append(placeholder);
  }

  if (menu.stock === 0) box.append(node('span', 'stock-tag', '품절'));
  return box;
}
let menuRequest = 0;
let menuSnapshot = null;
async function loadMenus() {
    const request = ++menuRequest;
    const menus = await api('/menus');
    if (request !== menuRequest) return;

    let removed = false;
    if (!pending()) {
        const available = new Set(menus.map(menu => menu.id));
        for (const id of state.cart.keys()) {
            if (!available.has(id)) {
                state.cart.delete(id);
                removed = true;
            }
        }
    }

    const snapshot = JSON.stringify(menus);
    if (snapshot !== menuSnapshot) {
        menuSnapshot = snapshot;
        state.menus = menus;
        renderMenus();
        renderCart();
    } else if (removed) {
        renderCart();
    }
    if (removed) toast('판매가 종료된 메뉴를 장바구니에서 뺐어요.');
}
function locked(){return state.busy||Boolean(pending());}
function renderMenus(){
  const root=$('menu-list');root.replaceChildren();
  for(const menu of state.menus) {
    const presentation = presentationFor(menu);
    const category = menu.category && menu.category !== 'MENU'
      ? menu.category
      : presentation?.category;
    if (state.category !== 'ALL' && state.category !== category) continue;

    const card = node('article', 'menu-card');
    card.append(menuImage(menu, presentation?.photo));
    const info = node('div', 'menu-info');
    info.append(node('h3', '', menu.name));
    if (menu.description) info.append(node('p', '', menu.description));
    const bottom=node('div','menu-bottom');bottom.append(node('span','price',money(menu.price)+'원'));
    const add=action('+','add',()=>changeCart(menu.id,1));add.setAttribute('aria-label',menu.name+' 담기');add.disabled=menu.stock===0||locked();bottom.append(add);info.append(bottom);card.append(info);root.append(card);
  }
  if(!root.childElementCount)root.append(node('p','empty','이 분류의 메뉴가 아직 없어요.'));
}
function pending(){if(!state.user)return null;try{return JSON.parse(sessionStorage.getItem('og-pending-'+state.user.id)||'null');}catch{return null;}}
function setPending(value){const key='og-pending-'+state.user.id;if(value)sessionStorage.setItem(key,JSON.stringify(value));else sessionStorage.removeItem(key);}
function changeCart(id,delta){
  if(locked())return;const menu=state.menus.find(m=>m.id===id);const q=(state.cart.get(id)||0)+delta;
  if(q>Math.min(menu.stock,20)){toast('주문 가능한 수량을 확인해 주세요.');return;}
  if(q<=0)state.cart.delete(id);else state.cart.set(id,q);renderCart();
}
function renderCart(){
  const root=$('cart-items');root.replaceChildren();let total=0,count=0;
  for(const [id,q]of state.cart){
    const menu=state.menus.find(m=>m.id===id);if(!menu)continue;total+=menu.price*q;count+=q;
    const item=node('div','cart-item'),top=node('div','cart-item-top'),bottom=node('div','cart-item-bottom'),quantity=node('div','quantity');
    top.append(node('strong','',menu.name));const remove=action('×','remove',()=>{state.cart.delete(id);renderCart();});remove.setAttribute('aria-label',menu.name+' 삭제');remove.disabled=locked();top.append(remove);
    const minus=action('−','',()=>changeCart(id,-1)),plus=action('+','',()=>changeCart(id,1));minus.setAttribute('aria-label',menu.name+' 수량 줄이기');plus.setAttribute('aria-label',menu.name+' 수량 늘리기');minus.disabled=plus.disabled=locked();quantity.append(minus,node('span','',q),plus);bottom.append(quantity,node('span','cart-item-price',money(menu.price*q)+'원'));item.append(top,bottom);root.append(item);
  }
  if(!count){const empty=node('div','empty-cart');empty.append(node('span','','♧'),document.createTextNode('아직 담긴 메뉴가 없어요.'));root.append(empty);}
  $('cart-count').textContent=count;$('cart-total').replaceChildren(document.createTextNode(money(total)),node('span','','원'));
  const checkout = $('checkout');
  $('demo-payment-result').disabled = state.busy || Boolean(pending());
  checkout.disabled = state.busy || (!count && !pending());
  checkout.textContent = state.busy ? '주문을 처리하고 있어요…'
    : pending() ? '이전 주문 결과 다시 확인'
    : !count ? '메뉴를 담아주세요'
    : !state.user ? '로그인하고 결제'
    : '결제';
  if(pending())$('checkout-message').textContent='이전 요청의 결과를 확인해 주세요. 같은 주문이 중복 생성되지 않도록 다시 확인합니다.';
}
async function checkout(){
  if(!state.user){openAuth();return;}if(state.busy)return;
  const paymentMethod = state.demoPayment ? $('demo-payment-result').value : state.tossClientKey ? 'TOSS_TEST' : 'CARD';
  const request=pending()||{key:crypto.randomUUID(),body:{items:[...state.cart].map(([menuId,quantity])=>({menuId,quantity})),paymentMethod}};
  if(!request.body.items.length)return;setPending(request);state.busy=true;renderMenus();renderCart();$('checkout-message').textContent='재고 확인 후 결제를 진행하고 있어요.';
  try{
    const order=await api('/orders',{method:'POST',headers:{'Idempotency-Key':request.key},body:JSON.stringify(request.body)});
    setPending(null);if(order.status!=='CANCELLED')state.cart.clear();$('checkout-message').textContent=order.message;toast(order.message);if(order.status!=='CANCELLED')showTab('orders');
    if (order.status === 'AWAITING_TOSS') {
      showPaymentNotice('결제창을 열고 있어요.');
      try { await openTossCheckout(order); }
      catch (error) { showPaymentNotice(error.message); }
    }
  }catch(error){
    if(error.status && error.status<500)setPending(null);
    $('checkout-message').textContent=error.message||'연결이 끊겼어요. 같은 주문 결과를 다시 확인해 주세요.';toast($('checkout-message').textContent);
  }finally{state.busy=false;renderMenus();await refreshOrderScreen();}
}
const customerViews = {menu:'메뉴', orders:'주문 내역', notifications:'알림', ai:'AI 도우미'};
function customerViewFromUrl(){
  const view=new URL(location.href).searchParams.get('view');
  return Object.hasOwn(customerViews,view)?view:'menu';
}
function showTab(tab, updateUrl=true){
  if(!Object.hasOwn(customerViews,tab))return;
  state.tab=tab;
  for(const name of Object.keys(customerViews))$(name+'-panel').hidden=name!==tab;
  $('hero').hidden=tab!=='menu';
  document.querySelectorAll('[data-tab]').forEach(b=>{
    const selected=b.dataset.tab===tab;
    b.classList.toggle('active',selected);
    b.setAttribute('aria-pressed',String(selected));
  });
  if(updateUrl&&customerViewFromUrl()!==tab){
    const page=new URL(location.href);
    if(tab==='menu')page.searchParams.delete('view');else page.searchParams.set('view',tab);
    history.pushState(null,'',page);
  }
  document.title=customerViews[tab]+' · 오더앤고';
  if(tab==='orders'||tab==='notifications')loadPrivate().catch(e=>toast(e.message));
  if(tab==='ai')refreshAiStatus();
}
let customerAiMode='MENU', customerAiBusy=false;
const customerAiLabels={
  MENU:{label:'취향을 알려주세요',placeholder:'달지 않은 커피를 마시고 싶어요.',button:'추천받기'},
  CHAT:{label:'카페에 대해 물어보세요',placeholder:'주문하고 나면 어떻게 픽업하나요?',button:'질문하기'},
  PAIR:{label:'어떤 조합이 좋을까요?',placeholder:'커피와 함께 먹기 좋은 디저트를 골라줘.',button:'조합 추천받기'}
};
async function refreshAiStatus(){
  const badge=$('customer-ai-status');
  try{
    const status=await api('/ai/status');
    badge.textContent=status.ready?'Gemma 3 · 연결됨':status.configured?'Gemma 준비 중':'Gemma 연결 안 됨';
    badge.classList.toggle('ready',status.ready);
    $('customer-ai-submit').disabled=customerAiBusy||!status.ready;
  }catch{
    badge.textContent='Gemma 연결 안 됨';badge.classList.remove('ready');
    $('customer-ai-submit').disabled=true;
  }
}
function setCustomerAiMode(mode){
  customerAiMode=mode;
  const label=customerAiLabels[mode];
  document.querySelectorAll('[data-customer-ai]').forEach(btn=>{
    const selected=btn.dataset.customerAi===mode;btn.classList.toggle('active',selected);btn.setAttribute('aria-pressed',String(selected));
  });
  $('customer-ai-question-label').textContent=label.label;
  $('customer-ai-message').placeholder=label.placeholder;
  $('customer-ai-message').required=mode==='CHAT';
  $('customer-ai-budget-label').hidden=$('customer-ai-budget').hidden=mode==='CHAT';
  $('customer-ai-submit').textContent=label.button;
}
function aiFacts(container,facts){
  container.replaceChildren(...facts.map(f=>{const item=node('div','ai-fact');item.append(node('span','',f.label),node('strong','',f.value));return item;}));
}
document.querySelectorAll('[data-customer-ai]').forEach(btn=>btn.addEventListener('click',()=>setCustomerAiMode(btn.dataset.customerAi)));
$('customer-ai-form').addEventListener('submit',async event=>{
  event.preventDefault();if(customerAiBusy)return;
  customerAiBusy=true;
  $('customer-ai-submit').disabled=true;
  document.querySelectorAll('[data-customer-ai]').forEach(btn=>btn.disabled=true);
  $('customer-ai-answer').textContent='Gemma가 생각하고 있어요…';
  $('customer-ai-meta').textContent='실시간 메뉴 확인 중';
  $('customer-ai-facts').replaceChildren();$('customer-ai-menus').replaceChildren();
  try{
    const budget=$('customer-ai-budget').value;
    const result=await api('/ai/customer',{method:'POST',body:JSON.stringify({mode:customerAiMode,
      message:$('customer-ai-message').value,budget:customerAiMode==='CHAT'||!budget?null:Number(budget),cartIds:[...state.cart.keys()]})});
    $('customer-ai-answer').textContent=result.answer;
    $('customer-ai-meta').textContent=result.model+' · 실제 생성 답변';
    aiFacts($('customer-ai-facts'),result.facts);
    for(const menu of result.menus){
      const row=node('div','ai-menu-result');
      const info=node('div');info.append(node('strong','',menu.name),node('p','',money(menu.price)+'원 · 재고 '+menu.stock+'개'));
      row.append(info,action('담기','button outline',async()=>{
        await loadMenus().catch(()=>{});
        if(!state.menus.some(m=>m.id===menu.id&&m.stock>0)){toast('현재 판매 가능한 메뉴가 아니에요.');return;}
        changeCart(menu.id,1);toast(menu.name+'을 담았어요.');
      }));$('customer-ai-menus').append(row);
    }
    if(result.menus.length>1)$('customer-ai-menus').append(action('조합 담고 주문하기','button primary',async()=>{
      await loadMenus().catch(()=>{});
      if(!result.menus.every(m=>state.menus.some(item=>item.id===m.id&&item.stock>0))){toast('재고가 바뀌었어요. 다시 추천받아 주세요.');return;}
      for(const menu of result.menus)if(!state.cart.has(menu.id))changeCart(menu.id,1);
      showTab('menu');
    }));
  }catch(error){$('customer-ai-answer').textContent=error.message;$('customer-ai-meta').textContent='답변을 받지 못했어요.';}
  finally{
    customerAiBusy=false;document.querySelectorAll('[data-customer-ai]').forEach(btn=>btn.disabled=false);refreshAiStatus();
  }
});
const statusNames = {
  CREATED:'주문 접수 중',
  STOCK_PENDING:'재고 확인 중',
  STOCK_RESERVED:'재고 확보',
  PAYMENT_PENDING:'결제 확인 중',
  AWAITING_TOSS:'결제 대기',
  TOSS_CONFIRMING:'결제 확인 중',
  CONFIRMED:'주문 확정',
  PREPARING:'준비 중',
  READY_FOR_PICKUP:'픽업 가능',
  PICKED_UP:'수령 완료',
  CANCEL_PENDING:'재고 복구 중',
  CANCELLED:'주문 취소',
  LEGACY_REVIEW:'이전 주문 확인 필요'
};
const statusStyles = {
  CONFIRMED:'',
  READY_FOR_PICKUP:'pickup-ready',
  PICKED_UP:'pickup-complete',
  CANCELLED:'cancelled'
};
function renderOrders(orders){
  const root=$('orders-list');root.replaceChildren();
  if(!orders.length){root.append(node('p','empty','아직 주문 내역이 없어요. 오늘의 첫 주문을 해보세요.'));return;}
  for(const order of orders){
    const card=node('article','history-card'),top=node('div','history-top');top.append(node('time','',date(order.createdAt)),node('span','status '+(statusStyles[order.status] ?? 'pending'),statusNames[order.status]||order.status));
    card.append(top,node('h3','',order.items.map(i=>(i.name||i.menuId)+' × '+i.quantity).join(', ')),node('p','',order.message),node('p','order-total',money(order.total)+'원'),node('div','history-meta','주문번호 '+order.id.slice(0,8)));
    if (order.status === 'AWAITING_TOSS' && tossReturn?.id !== order.id) {
      const buttons = node('div', 'payment-actions');
      if (state.tossClientKey) {
        const resume = action('결제 계속', 'button primary', () => updateTossOrder(order.id, false));
        resume.disabled = state.busy;
        buttons.append(resume);
      }
      const cancel = action('결제 취소', 'button outline', () => updateTossOrder(order.id, true));
      cancel.disabled = state.busy;
      buttons.append(cancel);
      card.append(buttons);
    }
    root.append(card);
  }
}
function renderNotifications(notifications){
  const root=$('notification-list');root.replaceChildren();const unread=notifications.filter(n=>!n.read).length;$('unread').textContent=unread;$('unread').hidden=!unread;
  if(!notifications.length){root.append(node('p','empty','주문 결과와 픽업 준비 소식이 여기에 표시돼요.'));return;}
  for(const n of notifications){const card=node('article','history-card notification-card'+(n.read?'':' unread'));card.append(node('time','',date(n.createdAt)),node('h3','',n.title),node('p','',n.message),node('div','history-meta','주문번호 '+n.orderId.slice(0,8)));if(!n.read)card.append(action('읽음으로 표시','button outline',async()=>{try{await api('/notifications/'+encodeURIComponent(n.id)+'/read',{method:'PATCH'});await loadPrivate();}catch(e){toast(e.message);}}));root.append(card);}
}
async function loadPrivate(){
  if(!state.user){for(const id of ['orders-list','notification-list']){const empty=node('div','empty');empty.append(node('p','','로그인하면 확인할 수 있어요.'),action('로그인하기','button outline',openAuth));$(id).replaceChildren(empty);}$('unread').hidden=true;return;}
  const [orders,notifications]=await Promise.allSettled([api('/orders'),api('/notifications')]);
  if(orders.status==='fulfilled')renderOrders(orders.value);else if(orders.reason.status===401){forgetLogin();toast('로그인이 만료되었어요. 다시 로그인해 주세요.');return;}
  else if(state.tab==='orders')$('orders-list').replaceChildren(node('p','empty',orders.reason.message));
  if(notifications.status==='fulfilled')renderNotifications(notifications.value);else if(state.tab==='notifications')$('notification-list').replaceChildren(node('p','empty',notifications.reason.message));
}
function openAuth(){if(!$('auth-dialog').open)$('auth-dialog').showModal();$('auth-error').textContent='';}
function updateAccount(){$('account-button').textContent=state.user?state.user.name+'님 · 로그아웃':'로그인 / 회원가입';}
function forgetLogin(){state.token=null;state.user=null;sessionStorage.removeItem('og-token');updateAccount();renderMenus();renderCart();loadPrivate();}

let postcodeSdk;
let postcodeSearch = 0;
function loadPostcodeSdk() {
  if (typeof window.kakao?.Postcode === 'function') return Promise.resolve(window.kakao.Postcode);
  if (!postcodeSdk) {
    postcodeSdk = new Promise((resolve, reject) => {
      const script = document.createElement('script');
      script.src = 'https://t1.kakaocdn.net/mapjsapi/bundle/postcode/prod/postcode.v2.js';
      script.async = true;
      const timer = setTimeout(failed, 12000);

      function failed() {
        clearTimeout(timer);
        script.remove();
        reject(new Error('카카오 주소 검색을 불러오지 못했어요. 인터넷 연결을 확인하고 다시 시도해 주세요.'));
      }

      script.addEventListener('error', failed, {once:true});
      script.addEventListener('load', () => {
        if (typeof window.kakao?.Postcode !== 'function') {
          failed();
          return;
        }
        clearTimeout(timer);
        resolve(window.kakao.Postcode);
      }, {once:true});
      document.head.append(script);
    }).catch(error => {
      postcodeSdk = undefined;
      throw error;
    });
  }
  return postcodeSdk;
}

function setPostcodeStatus(message) {
  const status = $('postcode-status');
  status.textContent = message;
  status.hidden = !message;
}

async function showPostcodeSearch() {
  const popup = $('postcode-dialog');
  const frame = $('postcode-frame');
  if (!popup.open) popup.showModal();
  const request = ++postcodeSearch;
  const current = () => popup.open && request === postcodeSearch;

  frame.replaceChildren();
  frame.hidden = true;
  $('retry-postcode').hidden = true;
  setPostcodeStatus('카카오 주소 검색을 불러오고 있어요.');

  try {
    const Postcode = await loadPostcodeSdk();
    if (!current()) return;
    frame.hidden = false;
    new Postcode({
      width:'100%',
      height:'100%',
      oncomplete(data) {
        if (!current() || !state.register || !$('auth-dialog').open) return;
        const selected = data.userSelectedType === 'J' ? data.jibunAddress : data.roadAddress;
        const address = (selected || data.address || '').trim();
        const postcode = data.zonecode;
        if (address.length < 5 || address.length > 200 || !/^\d{5}$/.test(postcode)) {
          setPostcodeStatus('이 주소를 입력할 수 없어요. 검색에서 다른 주소를 선택해 주세요.');
          return;
        }

        if ($('auth-address').value !== address || $('auth-postcode').value !== postcode) {
          $('auth-address-detail').value = '';
        }
        $('auth-postcode').value = postcode;
        $('auth-address').value = address;
        $('auth-error').textContent = '';
        popup.close();
        $('auth-address-detail').focus();
      }
    }).embed(frame, {autoClose:false});
    setPostcodeStatus('');
  } catch (error) {
    if (!current()) return;
    frame.hidden = true;
    setPostcodeStatus(error.message);
    $('retry-postcode').hidden = false;
  }
}

$('search-address').addEventListener('click', showPostcodeSearch);
$('retry-postcode').addEventListener('click', showPostcodeSearch);
$('close-postcode').addEventListener('click', () => $('postcode-dialog').close());
$('postcode-dialog').addEventListener('close', () => {
  if (!$('postcode-dialog').open) $('postcode-frame').replaceChildren();
});

function switchAuth() {
  state.register=!state.register;
  for(const id of ['address-field','address-detail-field','confirm-field','password-help'])$(id).hidden=!state.register;
  $('auth-password-confirm').required=state.register;
  $('auth-address').disabled=!state.register;$('auth-address-detail').disabled=!state.register;$('auth-password-confirm').disabled=!state.register;
  $('auth-password-confirm').value='';
  $('name-field').hidden=!state.register;$('auth-name').required=state.register;
  const identity = $('auth-email');
  identity.type = state.register ? 'email' : 'text';
  identity.placeholder = state.register ? 'you@example.com' : '';
  $('auth-email-label').textContent = state.register ? '이메일' : '이메일 또는 관리자 아이디';
  const password = $('auth-password');
  password.minLength = state.register ? 8 : 1;
  password.maxLength = state.register ? 72 : 128;
  password.autocomplete = state.register ? 'new-password' : 'current-password';
  $('auth-title').textContent=state.register?'여유로운 하루의 시작':'다시 만나 반가워요';
  $('auth-subtitle').textContent=state.register?'오더앤고와 함께 첫 주문을 시작해 보세요.':'로그인하고 나만의 한 잔을 주문해 보세요.';
  $('auth-submit').textContent=state.register?'회원가입':'로그인';
  $('auth-switch-label').textContent=state.register?'이미 계정이 있나요?':'아직 계정이 없나요?';
  $('switch-auth').textContent=state.register?'로그인':'회원가입';
  $('auth-error').textContent='';
}
$('auth-form').addEventListener('submit',async event=>{
  event.preventDefault();
  const registering = state.register;
  $('auth-submit').disabled = true;
  $('auth-error').textContent = '';
  try {
    const body={email:$('auth-email').value.trim(),password:$('auth-password').value};
    if (registering) {
      if(!/^[!-~]{8,72}$/.test(body.password)||!/[A-Za-z]/.test(body.password)||!/[0-9]/.test(body.password)||!/[^A-Za-z0-9]/.test(body.password))throw new Error('비밀번호는 공백 없이 영문·숫자·특수문자를 포함한 8~72자로 입력해 주세요.');
      if(body.password!==$('auth-password-confirm').value)throw new Error('비밀번호 확인이 일치하지 않습니다.');
      body.name=$('auth-name').value.trim();body.address=$('auth-address').value.trim();body.addressDetail=$('auth-address-detail').value.trim();
      if(!body.address || !$('auth-postcode').value){
        $('search-address').focus();
        throw new Error('주소 검색에서 기본주소를 선택해 주세요.');
      }
    }
    const result = await api(registering ? '/auth/register' : '/auth/login', {
      method:'POST',
      body:JSON.stringify(body)
    });
    if (!registering && result.staff === true) {
      state.token = null;
      state.user = null;
      sessionStorage.removeItem('og-token');
      $('auth-password').value = '';
      window.location.assign('/pickup.html');
      return;
    }

    state.token = result.accessToken;
    state.user = result.user;
    sessionStorage.setItem('og-token', state.token);
    $('auth-dialog').close();
    for (const id of ['auth-password','auth-password-confirm','auth-postcode','auth-address','auth-address-detail']) $(id).value = '';
    updateAccount();
    renderMenus();
    renderCart();
    await loadPrivate();
    toast(state.user.name+'님, 반가워요!');
    if (tossReturn) await confirmTossReturn();
  } catch (error) {
    $('auth-error').textContent=error.message;
  } finally {
    $('auth-submit').disabled=false;
  }
});
$('account-button').addEventListener('click',async()=>{if(!state.user){openAuth();return;}try{await api('/auth/session',{method:'DELETE'});forgetLogin();toast('로그아웃했어요.');}catch(e){toast(e.message);}});
$('close-auth').addEventListener('click',()=>$('auth-dialog').close());$('switch-auth').addEventListener('click',switchAuth);$('checkout').addEventListener('click',checkout);
$('retry-toss-result').addEventListener('click', confirmTossReturn);
document.querySelectorAll('[data-tab]').forEach(b=>b.addEventListener('click',()=>showTab(b.dataset.tab)));
window.addEventListener('popstate',()=>showTab(customerViewFromUrl(),false));
const menuFilters = document.querySelectorAll('[data-category]');
menuFilters.forEach(filter => filter.addEventListener('click', () => {
  state.category = filter.dataset.category;
  menuFilters.forEach(button => {
    const selected = button === filter;
    button.classList.toggle('active', selected);
    button.setAttribute('aria-pressed', String(selected));
  });
  renderMenus();
}));
document.querySelectorAll('.refresh').forEach(b=>b.addEventListener('click',()=>loadPrivate().catch(e=>toast(e.message))));
function refreshVisibleMenus() {
    if (!document.hidden && !state.busy) loadMenus().catch(() => {});
}
document.addEventListener('visibilitychange', refreshVisibleMenus);
const menuEvents = typeof EventSource === 'function' ? new EventSource('/api/menus/events') : null;
function refreshFromMenuEvent() {
    if (!state.busy) loadMenus().catch(() => {});
}
menuEvents?.addEventListener('open', refreshFromMenuEvent);
menuEvents?.addEventListener('menu-changed', refreshFromMenuEvent);
async function init(){
  showTab(customerViewFromUrl(),false);
  const page = new URL(window.location.href);
  if (page.searchParams.get('login') === '1') {
    if (state.register) switchAuth();
    openAuth();
    $('auth-email').focus();
    page.searchParams.delete('login');
    history.replaceState(history.state, '', page);
  }
  try{
    const config=await api('/config');
    state.demoPayment=config.testPayments===true&&page.searchParams.get('demo')==='1';
    $('demo-payment').hidden=!state.demoPayment;
    const key=config.tossClientKey;
    if(typeof key === 'string' && /^test_ck_[a-zA-Z0-9_-]+$/.test(key))state.tossClientKey=key;
  }catch{}
  if(state.token){try{state.user=await api('/auth/me');}catch(e){if(e.status===401)forgetLogin();else toast(e.message);}}
  updateAccount();try{await loadMenus();}catch(e){$('menu-list').replaceChildren(node('p','empty',e.message));}renderCart();await loadPrivate();
  if (tossReturn) await confirmTossReturn();
  setInterval(()=>{
    if (!menuEvents || menuEvents.readyState !== EventSource.OPEN) refreshVisibleMenus();
    if(!document.hidden&&state.user)loadPrivate().catch(()=>{});
    if(!document.hidden&&state.tab==='ai'&&!customerAiBusy)refreshAiStatus();
  },5000);
}
init().catch(e=>toast(e.message));
