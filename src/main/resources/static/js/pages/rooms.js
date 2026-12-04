import { api, optionalLogin, requireLogin, getToken, goLogin } from '../api.js';
import {
  mountHeader, esc, won, fmtDate, addDays, PERIOD_LABEL,
  toast, toastError, clearFieldErrors, showFieldErrors,
} from '../ui.js';

const PAGE_SIZE = 12;
const manwon = (n) => `${n / 10000}만 원`;

const state = { options: null, period: '', budget: '', page: 0, hasNext: false };

const $ = (id) => document.getElementById(id);

await optionalLogin();
mountHeader('rooms');

// ---------- R1 선택지 ----------
try {
  state.options = await api('/api/rooms/options', { login: false });
} catch (e) {
  toastError(e);
}
renderFilters();
loadRooms(true);

function renderFilters() {
  const periods = [{ periodType: '', label: '전체' }].concat(
    (state.options?.periods || []).map((p) => ({ periodType: p.periodType, label: PERIOD_LABEL[p.periodType] || p.periodType })),
  );
  $('period-chips').innerHTML = periods.map((p) => `
    <button type="button" class="chip" data-period="${p.periodType}" aria-pressed="${p.periodType === state.period}">${esc(p.label)}</button>
  `).join('');

  const select = $('budget-filter');
  const selected = state.options?.periods.find((p) => p.periodType === state.period);
  if (!selected) {
    select.innerHTML = '<option value="">기간을 먼저 골라 주세요</option>';
    select.disabled = true;
  } else {
    select.disabled = false;
    select.innerHTML = '<option value="">전체</option>' + selected.budgetLimits
      .map((b) => `<option value="${b}" ${String(b) === state.budget ? 'selected' : ''}>${manwon(b)}</option>`).join('');
  }
}

$('period-chips').addEventListener('click', (e) => {
  const btn = e.target.closest('[data-period]');
  if (!btn) return;
  state.period = btn.dataset.period;
  state.budget = '';
  renderFilters();
  loadRooms(true);
});

$('budget-filter').addEventListener('change', (e) => {
  state.budget = e.target.value;
  loadRooms(true);
});

$('more-btn').addEventListener('click', () => loadRooms(false));

// ---------- R3 공개 방 목록 (Slice) ----------
async function loadRooms(reset) {
  if (reset) { state.page = 0; $('room-list').innerHTML = ''; }
  try {
    const res = await api('/api/rooms', {
      login: false,
      query: { periodType: state.period, budgetLimit: state.budget, page: state.page, size: PAGE_SIZE },
    });
    $('room-list').insertAdjacentHTML('beforeend', res.content.map(roomCard).join(''));
    state.hasNext = res.hasNext;
    state.page += 1;

    const count = $('room-list').children.length;
    const label = state.period ? `${PERIOD_LABEL[state.period]} 챌린지` : '모든 기간';
    $('result-count').textContent = `${label} ${count}개${res.hasNext ? ' 이상' : ''}`;
    $('room-empty').classList.toggle('hidden', count > 0);
    $('empty-title').textContent = state.period
      ? `${PERIOD_LABEL[state.period]} 챌린지 중 모집 중인 방이 없어요`
      : '아직 모집 중인 챌린지가 없어요';
    $('more-btn').classList.toggle('hidden', !res.hasNext);
  } catch (e) {
    toastError(e);
  }
}

function roomCard(r) {
  const fill = Math.min(100, Math.round((r.memberCount / r.maxMembers) * 100));
  const excluded = r.excludedCategories?.length ? r.excludedCategories.join(', ') : '없음';
  return `
    <a class="room-card" href="/room.html?roomId=${encodeURIComponent(r.roomId)}">
      <div class="badges"><span class="badge">${esc(PERIOD_LABEL[r.periodType] || r.periodType)}</span><span class="small muted">${fmtDate(r.startDate)} 시작</span></div>
      <h2>${esc(r.title)}</h2>
      <dl>
        <dt>상한선</dt><dd>${won(r.budgetLimit)}</dd>
        <dt>제외</dt><dd>${esc(excluded)}</dd>
        <dt>만든 사람</dt><dd>${esc(r.creatorNickname)}</dd>
      </dl>
      <div style="display:flex;flex-direction:column;gap:6px">
        <div class="progress" style="height:6px"><div style="width:${fill}%"></div></div>
        <span class="small muted">${r.memberCount} / ${r.maxMembers}명</span>
      </div>
    </a>`;
}

// ---------- R6 초대 코드로 참여 ----------
$('invite-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  const inviteCode = $('invite-code').value.trim().toUpperCase();
  if (!/^[A-Z0-9]{8}$/.test(inviteCode)) { toast('초대 코드 8자리를 확인해 주세요.', 'error'); return; }
  if (!(await requireLogin())) return;
  try {
    const p = await api('/api/rooms/participants', { method: 'POST', body: { inviteCode } });
    location.href = `/room.html?roomId=${p.roomId}`;
  } catch (err) {
    toastError(err); // INVALID_INVITE_CODE, ALREADY_PARTICIPATING, ROOM_FULL, PAYMENT_LINK_REQUIRED ...
  }
});

// ---------- 방 만들기 팝업 ----------
const dialog = $('create-dialog');
const form = $('create-form');

document.querySelectorAll('#open-create, [data-open-create]').forEach((b) => b.addEventListener('click', openCreate));
dialog.querySelectorAll('[data-close]').forEach((b) => b.addEventListener('click', () => dialog.close()));

function openCreate() {
  if (!getToken()) { goLogin(); return; }
  if (!state.options) { toast('방 만들기 선택지를 불러오지 못했어요.', 'error'); return; }
  const o = state.options;
  form.reset();
  clearFieldErrors(form);
  $('c-error').classList.add('hidden');

  $('c-periods').innerHTML = o.periods.map((p, i) => `
    <label class="option"><input type="radio" name="periodType" value="${p.periodType}" ${i === 0 ? 'checked' : ''}>
      <span><strong>${PERIOD_LABEL[p.periodType]}</strong><small class="muted">${p.days}일</small></span></label>`).join('');
  $('c-excluded').innerHTML = o.excludableCategories.map((c) => `
    <label><input type="checkbox" name="excludedCategoryIds" value="${c.categoryId}"> ${esc(c.name)}</label>`).join('');

  const start = $('c-start');
  start.min = o.startDateRange.from;
  if (o.startDateRange.to) start.max = o.startDateRange.to; else start.removeAttribute('max');
  start.value = o.startDateRange.from;

  renderBudgets();
  renderSchedule();
  dialog.showModal();
  $('c-title').focus();
}

function selectedPeriod() {
  const v = form.querySelector('input[name="periodType"]:checked')?.value;
  return state.options.periods.find((p) => p.periodType === v);
}

function renderBudgets() {
  const p = selectedPeriod();
  $('c-budgets').innerHTML = p.budgetLimits.map((b, i) => `
    <label class="option"><input type="radio" name="budgetLimit" value="${b}" ${i === 1 ? 'checked' : ''}>
      <span>${manwon(b)}</span></label>`).join('');
}

function renderSchedule() {
  const p = selectedPeriod();
  const s = $('c-start').value;
  if (!p || !s) { $('c-schedule').textContent = ''; return; }
  const end = addDays(s, p.days - 1);
  $('c-schedule').textContent =
    `${fmtDate(s)} 00:00 시작 ~ ${fmtDate(end)} 종료, ${fmtDate(addDays(end, 1))} 00:01에 정산돼요. 시작일에 2명이 안 되면 방은 취소돼요.`;
}

form.addEventListener('change', (e) => {
  if (e.target.name === 'periodType') { renderBudgets(); renderSchedule(); }
  if (e.target.name === 'startDate') renderSchedule();
  if (e.target.name === 'excludedCategoryIds') {
    // 제외 카테고리는 최대 4개
    const checked = form.querySelectorAll('input[name="excludedCategoryIds"]:checked');
    if (checked.length > 4) e.target.checked = false;
  }
});

form.addEventListener('submit', async (e) => {
  e.preventDefault();
  clearFieldErrors(form);
  $('c-error').classList.add('hidden');

  const fd = new FormData(form);
  const body = {
    title: String(fd.get('title') || '').trim(),
    periodType: fd.get('periodType'),
    budgetLimit: Number(fd.get('budgetLimit')),
    startDate: fd.get('startDate'),
    visibility: fd.get('visibility'),
    maxMembers: Number(fd.get('maxMembers')),
    excludedCategoryIds: fd.getAll('excludedCategoryIds').map(Number),
  };

  const errors = {};
  if (body.title.length < 1 || body.title.length > 30) errors.title = '제목은 1~30자로 입력해 주세요.';
  if (!body.startDate) errors.startDate = '시작일을 골라 주세요.';
  if (!Number.isInteger(body.maxMembers) || body.maxMembers < 2 || body.maxMembers > 50) errors.maxMembers = '정원은 2~50명이에요.';
  if (Object.keys(errors).length) { showFieldErrors(form, errors); return; }

  const submit = $('c-submit');
  submit.disabled = true;
  try {
    const created = await api('/api/rooms', { method: 'POST', body });
    dialog.close();
    toast('방을 만들었어요.');
    location.href = `/room.html?roomId=${created.roomId}`;
  } catch (err) {
    if (Object.keys(err.fieldErrors).length) showFieldErrors(form, err.fieldErrors);
    else { $('c-error').textContent = err.message; $('c-error').classList.remove('hidden'); }
  } finally {
    submit.disabled = false;
  }
});
