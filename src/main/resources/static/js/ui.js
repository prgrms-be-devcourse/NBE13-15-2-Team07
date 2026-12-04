import { api, getToken, setToken } from './api.js';

// ---------- 문자열 ----------
export function esc(value) {
  return String(value ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

export function won(n) {
  return n === null || n === undefined ? '-' : Number(n).toLocaleString('ko-KR') + '원';
}

// 키는 백엔드 PeriodType enum 이름(WEEK1, WEEK2, WEEK4)과 같아야 한다 (밑줄 없음)
export const PERIOD_LABEL = { WEEK1: '1주', WEEK2: '2주', WEEK4: '4주' };
export const PERIOD_DAYS = { WEEK1: 7, WEEK2: 14, WEEK4: 28 };
export const ROOM_STATUS = { RECRUITING: '모집 중', IN_PROGRESS: '진행 중', SETTLING: '정산 중', SETTLED: '정산 완료', DELETED: '취소됨' };
export const PART_STATUS = { ACTIVE: '참여 중', JOINED: '참여 중', LEFT: '참여 취소', GIVEN_UP: '포기', COMPLETED: '정산 완료', ROOM_CANCELED: '인원 미달로 취소됨' };
export const EXCLUDED_REASON = { GAVE_UP: '챌린지를 포기했어요', OVER_BUDGET: '상한선을 넘었어요', UNLINKED: '진행 중에 통장 연결을 해제했어요' };

// ---------- 날짜 (모두 서울 기준) ----------
const DOW = '일월화수목금토';

export function fmtDate(ymd) {
  if (!ymd) return '-';
  const [y, m, d] = ymd.split('-').map(Number);
  const dow = DOW[new Date(Date.UTC(y, m - 1, d)).getUTCDay()];
  return `${m}/${d}(${dow})`;
}

export function addDays(ymd, n) {
  const [y, m, d] = ymd.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d + n)).toISOString().slice(0, 10);
}

export function todaySeoul() {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul' }).format(new Date());
}

export function fmtDateTime(iso) {
  if (!iso) return '-';
  const parts = new Intl.DateTimeFormat('ko-KR', {
    timeZone: 'Asia/Seoul', month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(new Date(iso));
  const get = (t) => parts.find((p) => p.type === t)?.value;
  return `${get('month')}/${get('day')} ${get('hour')}:${get('minute')}`;
}

export function daysUntil(ymd) {
  const [y, m, d] = ymd.split('-').map(Number);
  const [ty, tm, td] = todaySeoul().split('-').map(Number);
  return Math.round((Date.UTC(y, m - 1, d) - Date.UTC(ty, tm - 1, td)) / 86400000);
}

// ---------- URL ----------
export function param(name) {
  return new URLSearchParams(location.search).get(name);
}

// ---------- 헤더 ----------
export function mountHeader(active) {
  const el = document.getElementById('app-header');
  if (!el) return;
  const loggedIn = !!getToken();
  el.className = 'site-header';
  el.innerHTML = `
    <div class="container header-inner">
      <a class="brand" href="/index.html"><img src="/images/mascot.png" alt="" width="32" height="32">절약 챌린지</a>
      <nav class="nav" aria-label="주 메뉴">
        <a href="/rooms.html" ${active === 'rooms' ? 'aria-current="page"' : ''}>챌린지 찾기</a>
        <a href="/mypage.html" ${active === 'my' ? 'aria-current="page"' : ''}>마이페이지</a>
      </nav>
      <div class="header-actions">
        ${loggedIn && active
          ? '<a class="tier-chip hidden" id="tier-chip" href="/mypage.html"></a>' : ''}
        ${loggedIn
          ? '<button type="button" class="btn btn-ghost btn-sm" id="logout-btn">로그아웃</button>'
          : '<a class="btn btn-kakao btn-sm" href="/login.html">카카오 로그인</a>'}
      </div>
    </div>`;

  // 챌린지 찾기부터(헤더 메뉴가 선택된 화면) 내 티어를 보여 준다. 실패해도 헤더는 그대로 둔다.
  const chip = document.getElementById('tier-chip');
  if (chip) {
    import('./tier.js')
      .then(({ fetchTier }) => fetchTier())
      .then((t) => {
        chip.textContent = t.tier;
        chip.setAttribute('aria-label', `내 티어 ${t.tier}, ${t.score}점. 마이페이지에서 자세히 보기`);
        chip.classList.remove('hidden');
      })
      .catch(() => { /* 티어를 못 불러와도 다른 화면 기능에는 영향 없음 */ });
  }

  document.getElementById('logout-btn')?.addEventListener('click', async () => {
    try { await api('/api/auth/logout', { method: 'POST' }); } catch (_) { /* 이미 만료돼도 로그아웃 처리 */ }
    setToken(null);
    location.href = '/index.html';
  });
}

// ---------- 토스트 ----------
let region;
export function toast(message, type = 'info') {
  if (!region) {
    region = document.createElement('div');
    region.className = 'toast-region';
    region.setAttribute('role', 'status');
    region.setAttribute('aria-live', 'polite');
    document.body.appendChild(region);
  }
  const t = document.createElement('div');
  t.className = 'toast' + (type === 'error' ? ' toast-error' : '');
  t.textContent = message;
  region.appendChild(t);
  setTimeout(() => t.remove(), 3500);
}

export function toastError(err) {
  toast(err?.message || '요청을 처리하지 못했어요.', 'error');
}

// ---------- 확인 다이얼로그 ----------
export function confirmDialog({ title, body, confirmText = '확인', danger = false }) {
  return new Promise((resolve) => {
    const d = document.createElement('dialog');
    d.className = 'dialog-sm';
    d.setAttribute('aria-labelledby', 'confirm-title');
    d.innerHTML = `
      <div class="dialog-body">
        <h2 id="confirm-title" style="font-size:20px">${esc(title)}</h2>
        <p class="muted">${esc(body)}</p>
      </div>
      <div class="dialog-foot">
        <button type="button" class="btn btn-ghost" data-v="0">닫기</button>
        <button type="button" class="btn ${danger ? 'btn-danger' : 'btn-primary'}" data-v="1">${esc(confirmText)}</button>
      </div>`;
    document.body.appendChild(d);
    const done = (v) => { d.close(); d.remove(); resolve(v); };
    d.addEventListener('click', (e) => {
      const v = e.target.closest('[data-v]')?.dataset.v;
      if (v !== undefined) done(v === '1');
    });
    d.addEventListener('cancel', (e) => { e.preventDefault(); done(false); });
    d.showModal();
  });
}

// ---------- 폼 오류 표시 ----------
export function clearFieldErrors(form) {
  form.querySelectorAll('.field-error').forEach((el) => { el.textContent = ''; });
}

export function showFieldErrors(form, fieldErrors) {
  Object.entries(fieldErrors || {}).forEach(([name, msg]) => {
    const el = form.querySelector(`[data-error-for="${name}"]`);
    if (el) el.textContent = msg;
  });
}

// ---------- 내 참여 찾기 ----------
// 방 상세(R4)에는 participationId가 없어서, 진행 중이면 U1, 끝났으면 U3에서 찾는다.
export async function findMyParticipation(roomId) {
  const me = await api('/api/users/me');
  const cur = me.currentParticipation;
  if (cur && Number(cur.roomId) === Number(roomId)) return { me, participationId: cur.participationId };
  const finished = await api('/api/users/me/participations', { query: { status: 'FINISHED', page: 0, size: 50 } });
  const found = finished.content.find((p) => Number(p.roomId) === Number(roomId));
  return { me, participationId: found?.participationId ?? null };
}
