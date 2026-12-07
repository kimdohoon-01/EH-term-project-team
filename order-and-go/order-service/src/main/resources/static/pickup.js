const stages = [
  { status: 'CONFIRMED', label: '주문 확정', next: 'PREPARING', action: '준비 시작' },
  { status: 'PREPARING', label: '준비 중', next: 'READY_FOR_PICKUP', action: '준비 완료' },
  { status: 'READY_FOR_PICKUP', label: '픽업 가능', next: 'PICKED_UP', action: '수령 완료' }
];

const categoryLabels = {COFFEE: '커피', NON_COFFEE: '논커피', DESSERT: '디저트'};
const statusLabels = {
  CREATED: '주문 접수 중',
  STOCK_PENDING: '재고 확인 중',
  STOCK_RESERVED: '재고 확보',
  PAYMENT_PENDING: '결제 확인 중',
  AWAITING_TOSS: '결제 대기',
  TOSS_CONFIRMING: '토스 결제 확인 중',
  CONFIRMED: '주문 확정',
  PREPARING: '준비 중',
  READY_FOR_PICKUP: '픽업 가능',
  PICKED_UP: '수령 완료',
  CANCEL_PENDING: '재고 복구 중',
  CANCELLED: '주문 취소',
  LEGACY_REVIEW: '이전 주문 확인 필요'
};
const statusStyles = {
  CONFIRMED: '',
  READY_FOR_PICKUP: 'pickup-ready',
  PICKED_UP: 'pickup-complete',
  CANCELLED: 'cancelled'
};

const byId = id => document.getElementById(id);
const access = byId('staff-access');
const loginLink = byId('staff-login');
const workspace = byId('staff-workspace');
const panelContainer = byId('staff-panels');
const tabs = [...workspace.querySelectorAll('[data-staff-view]')];
const refreshButton = byId('staff-refresh');
const logoutButton = byId('staff-logout');
const feedback = byId('pickup-feedback');
const columns = byId('pickup-stages');
const menuForm = byId('staff-menu-form');
const menuList = byId('staff-menu-list');
const historyList = byId('staff-history-list');
const formatDate = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short' });
const formatPrice = new Intl.NumberFormat('ko-KR');

let orders = [];
let currentView = 'pickup';

function element(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function showFeedback(message, isError = false) {
  feedback.textContent = message;
  feedback.classList.toggle('error-text', isError);
}

function setBusy(busy) {
  refreshButton.disabled = busy;
  logoutButton.disabled = busy;
  panelContainer.setAttribute('aria-busy', String(busy));
  for (const tab of tabs) tab.disabled = busy;
  for (const control of panelContainer.querySelectorAll('button, input, select')) control.disabled = busy;
}

async function request(path, options = {}) {
  const response = await fetch('/shop/api/staff' + path, {
    cache: 'no-store',
    credentials: 'same-origin',
    ...options
  });
  const body = await response.json().catch(() => null);
  if (!response.ok) {
    const error = new Error(body?.message ?? '주문 서비스에 연결할 수 없어요.');
    error.status = response.status;
    throw error;
  }
  return body;
}

function jsonRequest(method, body) {
  return {method, headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)};
}

function showLogin() {
  orders = [];
  columns.replaceChildren();
  menuList.replaceChildren();
  historyList.replaceChildren();
  workspace.hidden = true;
  panelContainer.hidden = true;
  access.hidden = false;
  loginLink.focus();
}

function reportError(error) {
  if (error.status === 401 || error.status === 403) {
    showLogin();
    showFeedback('');
    return;
  }
  showFeedback(error.message, true);
}

function orderItems(order) {
  const items = element('ul', 'pickup-items');
  for (const item of order.items) {
    items.append(element('li', '', (item.name || item.menuId) + ' × ' + item.quantity));
  }
  return items;
}

function orderTime(order) {
  const time = element('time', '', formatDate.format(new Date(order.createdAt)));
  time.dateTime = order.createdAt;
  return time;
}

function orderCard(order, stage) {
  const id = order.id.slice(0, 8);
  const article = element('article', 'history-card pickup-order');
  const summary = element('div', 'pickup-order-summary');
  summary.append(element('h4', '', '주문 ' + id), orderTime(order));

  const bottom = element('div', 'pickup-order-bottom');
  const next = element('button', 'button primary', stage.action);
  next.id = 'pickup-' + order.id;
  next.type = 'button';
  next.setAttribute('aria-label', '주문 ' + id + ' ' + stage.action);
  next.addEventListener('click', () => advance(order, stage));
  bottom.append(element('strong', '', formatPrice.format(order.total) + '원'), next);

  article.append(summary, orderItems(order), bottom);
  return article;
}

function renderOrders() {
  const fragment = document.createDocumentFragment();
  for (const stage of stages) {
    const active = orders.filter(order => order.status === stage.status);
    const column = element('section', 'pickup-stage');
    const heading = element('div', 'pickup-stage-heading');
    heading.append(element('h3', '', stage.label), element('span', 'count', active.length));

    const cards = element('div', 'pickup-stage-cards');
    if (active.length === 0) cards.append(element('p', 'pickup-empty', '해당 주문 없음'));
    for (const order of active) cards.append(orderCard(order, stage));

    column.append(heading, cards);
    fragment.append(column);
  }
  columns.replaceChildren(fragment);
}

async function advance(order, stage) {
  setBusy(true);
  showFeedback('주문 상태를 변경하고 있어요.');
  let focusTarget;
  try {
    const updated = await request('/orders/' + encodeURIComponent(order.id) + '/pickup',
      jsonRequest('PATCH', {status: stage.next}));
    orders = updated.status === 'PICKED_UP'
      ? orders.filter(current => current.id !== updated.id)
      : orders.map(current => current.id === updated.id ? updated : current);
    renderOrders();
    showFeedback('주문 ' + updated.id.slice(0, 8) + ' · ' + (updated.message || stage.action));
    focusTarget = byId('pickup-' + order.id) ?? refreshButton;
  } catch (error) {
    if (error.status === 409) {
      // Another employee may have updated the same order. Reload before offering the next action.
      try {
        orders = await request('/orders');
        renderOrders();
      } catch (refreshError) {
        reportError(refreshError);
        return;
      }
      focusTarget = byId('pickup-' + order.id) ?? refreshButton;
    }
    reportError(error);
  } finally {
    setBusy(false);
    focusTarget?.focus();
  }
}

function historyCard(order) {
  const card = element('article', 'history-card staff-history-card');
  const heading = element('div', 'history-top');
  heading.append(
    element('h3', '', '주문 ' + order.id.slice(0, 8)),
    element('span', 'status ' + (statusStyles[order.status] ?? 'pending'), statusLabels[order.status] ?? order.status)
  );
  card.append(heading, orderTime(order), orderItems(order), element('p', 'order-total', formatPrice.format(order.total) + '원'));
  return card;
}

async function loadHistory() {
  const history = await request('/orders/history');
  historyList.replaceChildren(...(history.length
    ? history.map(historyCard)
    : [element('p', 'pickup-empty', '아직 주문 내역이 없어요.')]));
}

function menuRow(menu) {
  const row = element('article', 'staff-menu-row');
  const details = element('div');
  const detailsText = [categoryLabels[menu.category] ?? '미분류', formatPrice.format(menu.price) + '원', '현재 재고 ' + menu.stock + '개'];
  if (menu.active === false) detailsText.push('판매 중지');
  details.append(element('h4', '', menu.name), element('p', '', detailsText.join(' · ')));

  const stockForm = element('form', 'staff-stock-form');
  const label = element('label', '', '새 재고 (개)');
  const amount = element('input');
  amount.id = 'stock-' + menu.id;
  amount.type = 'number';
  amount.inputMode = 'numeric';
  amount.min = '0';
  amount.max = '1000000';
  amount.step = '1';
  amount.required = true;
  amount.value = String(menu.stock);
  amount.setAttribute('aria-label', menu.name + ' 새 재고');
  label.append(amount);
  const submit = element('button', 'button outline', '재고 저장');
  submit.type = 'submit';
  stockForm.append(label, submit);
  stockForm.addEventListener('submit', event => {
    event.preventDefault();
    updateStock(menu, amount.valueAsNumber, row);
  });

  row.append(details, stockForm);
  return row;
}

async function loadMenus() {
  const menus = await request('/menus');
  menuList.replaceChildren(element('h3', '', '등록된 메뉴'), ...(menus.length
    ? menus.map(menuRow)
    : [element('p', 'pickup-empty', '등록된 메뉴가 없어요.')]));
}

async function updateStock(menu, stock, row) {
  if (stock === menu.stock) {
    showFeedback('입력한 수량이 현재 재고와 같아요.');
    return;
  }
  setBusy(true);
  showFeedback('재고를 저장하고 있어요.');
  let focusAmount = false;
  try {
    const updated = await request('/menus/' + encodeURIComponent(menu.id) + '/stock',
      jsonRequest('PATCH', {stock, expectedStock: menu.stock}));
    row.replaceWith(menuRow({...menu, stock, ...updated}));
    showFeedback(menu.name + ' 재고를 저장했어요.');
    focusAmount = true;
  } catch (error) {
    if (error.status !== 409) {
      reportError(error);
      return;
    }

    try {
      await loadMenus();
      showFeedback('재고가 바뀌었어요. 현재 수량을 확인하고 다시 저장해 주세요.', true);
      focusAmount = true;
    } catch (refreshError) {
      reportError(refreshError);
    }
  } finally {
    setBusy(false);
    if (focusAmount) byId('stock-' + menu.id)?.focus();
  }
}

menuForm.addEventListener('submit', async event => {
  event.preventDefault();
  const values = new FormData(menuForm);
  const menu = {
    name: values.get('name').trim(),
    category: values.get('category'),
    price: Number(values.get('price')),
    stock: Number(values.get('stock'))
  };
  if (!menu.name) {
    showFeedback('메뉴 이름을 입력해 주세요.', true);
    return;
  }

  setBusy(true);
  showFeedback('새 메뉴를 등록하고 있어요.');
  try {
    await request('/menus', jsonRequest('POST', menu));
    menuForm.reset();
    try {
      await loadMenus();
      showFeedback(menu.name + ' 메뉴를 등록했어요.');
    } catch (refreshError) {
      if (refreshError.status === 401 || refreshError.status === 403) throw refreshError;
      showFeedback('새 메뉴를 등록했어요. 목록은 새로고침해 주세요.');
    }
  } catch (error) {
    reportError(error);
  } finally {
    setBusy(false);
  }
});

async function loadOrders() {
  orders = await request('/orders');
  renderOrders();
}

const views = {
  pickup: {section: byId('pickup-queue'), load: loadOrders},
  menus: {section: byId('staff-menus'), load: loadMenus},
  history: {section: byId('staff-history'), load: loadHistory}
};

async function loadView(view = currentView) {
  currentView = view;
  for (const tab of tabs) {
    const selected = tab.dataset.staffView === view;
    tab.classList.toggle('active', selected);
    tab.setAttribute('aria-pressed', String(selected));
  }
  for (const [name, panel] of Object.entries(views)) panel.section.hidden = name !== view;

  setBusy(true);
  showFeedback('불러오고 있어요.');
  try {
    await views[view].load();
    access.hidden = true;
    workspace.hidden = false;
    panelContainer.hidden = false;
    showFeedback('');
  } catch (error) {
    reportError(error);
  } finally {
    setBusy(false);
  }
}

for (const tab of tabs) tab.addEventListener('click', () => loadView(tab.dataset.staffView));
refreshButton.addEventListener('click', () => loadView());
logoutButton.addEventListener('click', async () => {
  setBusy(true);
  try {
    await request('/session', {method: 'DELETE'});
    window.location.replace('/');
  } catch (error) {
    reportError(error);
  } finally {
    setBusy(false);
  }
});

loadView();
