import { api, requireLogin } from '../api.js';
import {
  mountHeader, esc, won, fmtDate, fmtDateTime, daysUntil, param,
  ROOM_STATUS, toast, toastError, confirmDialog,
} from '../ui.js';

const page = document.getElementById('dash-page');
const PAGE_SIZE = 20;
const state = { pid: null, date: '', categoryId: '', page: 0, start: '', end: '' };

if (await requireLogin()) {
  mountHeader('my');
  init();
}

async function init() {
  state.pid = param('participationId');
  if (!state.pid) {
    const me = await api('/api/users/me'); // U1
    state.pid = me.currentParticipation?.participationId;
  }
  if (!state.pid) {
    page.innerHTML = `<div class="empty"><strong style="font-size:18px">참여 중인 챌린지가 없어요</strong>
      <a class="btn btn-primary" href="/rooms.html">챌린지 찾기</a></div>`;
    return;
  }

  let dash;
  try {
    dash = await api('/api/participations/dashboard'); // P1 (로그인 사용자 기준, id 없음)
  } catch (e) {
    const msg = e.code === 'ROOM_CANCELED' ? '인원이 모자라 취소된 방이에요.' : e.message;
    page.innerHTML = `<div class="empty"><strong>${esc(msg)}</strong><a class="btn btn-ghost" href="/mypage.html">마이페이지</a></div>`;
    return;
  }

  // E2는 기간(start~end)이 필수라서, 날짜를 고르기 전에는 방 전체 기간으로 조회한다
  state.start = dash.startDate;
  state.end = dash.endDate;

  const [room, categories] = await Promise.all([
    api(`/api/rooms/${dash.roomId}`, { login: false }).catch(() => null), // R4
    api('/api/categories', { login: false }).catch(() => []), // E6
  ]);

  render(dash, room, categories);
  loadExpenses(true);
}

function render(d, room, categories) {
  const ratio = d.budgetLimit ? Math.round((d.usedAmount / d.budgetLimit) * 1000) / 10 : 0;
  const over = d.remaining < 0;
  const status = room?.status;
  const dleft = daysUntil(d.endDate);

  page.innerHTML = `
    <div class="page-head">
      <div style="display:flex;flex-direction:column;gap:8px">
        <div class="badges">
          ${status ? `<span class="badge badge-primary">${ROOM_STATUS[status] || status}</span>` : ''}
          <span class="small muted">${fmtDate(d.startDate)} ~ ${fmtDate(d.endDate)}${dleft >= 0 && status === 'IN_PROGRESS' ? ` · D-${dleft}` : ''}</span>
        </div>
        <h1>${esc(room?.title || '내 챌린지')}</h1>
      </div>
      <a href="/room.html?roomId=${d.roomId}" class="small">방 정보 보기</a>
    </div>

    <section class="stats" aria-label="요약">
      <div class="card" style="grid-column:span 2;min-width:0">
        <span class="muted small">남은 예산</span>
        <strong style="font-size:36px;color:${over ? 'var(--danger)' : 'inherit'}">${won(d.remaining)}</strong>
        <div class="progress ${over ? 'over' : ''}" role="img" aria-label="상한선의 ${ratio}% 사용"><div style="width:${Math.min(100, ratio)}%"></div></div>
        <div style="display:flex;justify-content:space-between" class="small muted"><span>사용 ${won(d.usedAmount)}</span><span>상한선 ${won(d.budgetLimit)}</span></div>
      </div>
      <div class="card" style="gap:4px">
        <span class="muted small">하루 권장액</span>
        <strong style="font-size:24px">${d.dailyRecommended === null ? '-' : won(d.dailyRecommended)}</strong>
        <span class="small muted">${d.remainingDays != null ? `남은 ${d.remainingDays}일 기준 (오늘 포함)` : '진행 중에만 계산돼요'}</span>
      </div>
      <div class="card" style="gap:4px">
        <span class="muted small">제외 금액</span>
        <strong style="font-size:24px">${won(d.excludedAmount)}</strong>
        <span class="small muted">${esc(room?.excludedCategories?.map((c) => c.name).join(', ') || '제외 카테고리 없음')}</span>
      </div>
    </section>

    <div class="two-col">
      <section class="card main-col" aria-label="지출 내역">
        <div class="page-head" style="align-items:center">
          <h2 style="font-size:18px">지출 내역</h2>
          <div style="display:flex;flex-wrap:wrap;gap:8px">
            <label for="f-date" class="sr-only">날짜</label>
            <input id="f-date" type="date" class="input" style="height:40px;width:auto" min="${d.startDate}" max="${d.endDate}">
            <label for="f-cat" class="sr-only">카테고리</label>
            <select id="f-cat" class="input" style="height:40px;width:auto">
              <option value="">카테고리 전체</option>
              ${categories.map((c) => `<option value="${c.categoryId}">${esc(c.name)}</option>`).join('')}
            </select>
          </div>
        </div>
        <div class="notice" id="totals"></div>
        <div class="table-wrap">
          <table>
            <thead><tr><th>결제 시각</th><th>가맹점</th><th>카테고리</th><th class="num">금액</th></tr></thead>
            <tbody id="expense-rows"></tbody>
          </table>
        </div>
        <p id="expense-empty" class="muted hidden" style="text-align:center;padding:24px 0">이 조건에 맞는 지출이 없어요. 결제가 승인되면 여기에 자동으로 들어와요.</p>
        <button type="button" id="more-btn" class="btn btn-ghost hidden" style="align-self:center">더 보기</button>
      </section>

      <aside class="side-col">
        <div class="card">
          <strong>지출은 이렇게 기록돼요</strong>
          <ul style="margin:0;padding-left:18px;font-size:14px;display:flex;flex-direction:column;gap:6px">
            <li>연결한 통장에서 승인된 결제만 들어와요.</li>
            <li>결제가 취소되면 지출에서도 지워져요.</li>
            <li>업종코드로 카테고리가 정해지고, 없으면 기타예요.</li>
          </ul>
        </div>
        ${status === 'IN_PROGRESS' ? `
        <div class="card">
          <strong>챌린지 포기</strong>
          <span class="small muted">포기하면 순위·통계에서 빠지고, 내일 00:00부터 다른 방에 참여할 수 있어요. 남은 인원이 2명 미만이 되면 방은 자동으로 취소돼요.</span>
          <button type="button" class="btn btn-ghost" id="give-up">포기하기</button>
        </div>` : ''}
        ${status === 'SETTLED' ? `<a class="btn btn-primary" href="/result.html?participationId=${state.pid}">결과 보기</a>` : ''}
      </aside>
    </div>`;

  document.getElementById('f-date').addEventListener('change', (e) => { state.date = e.target.value; loadExpenses(true); });
  document.getElementById('f-cat').addEventListener('change', (e) => { state.categoryId = e.target.value; loadExpenses(true); });
  document.getElementById('more-btn').addEventListener('click', () => loadExpenses(false));
  document.getElementById('give-up')?.addEventListener('click', giveUp);
}

async function loadExpenses(reset) {
  const rows = document.getElementById('expense-rows');
  if (reset) { state.page = 0; rows.innerHTML = ''; }
  try {
    const res = await api('/api/expenses', { // E2
      query: {
        start: state.date || state.start,
        end: state.date || state.end,
        categoryId: state.categoryId,
        page: state.page,
        size: PAGE_SIZE,
      },
    });
    rows.insertAdjacentHTML('beforeend', res.content.map((e) => `
      <tr>
        <td class="muted">${fmtDateTime(e.spentAt)}</td>
        <td>${esc(e.merchantName)}</td>
        <td>${esc(e.categoryName)} ${e.excluded ? '<span class="badge" style="margin-left:4px">제외됨</span>' : ''}</td>
        <td class="num" style="font-weight:700;${e.excluded ? 'color:var(--muted)' : ''}">${won(e.amount)}</td>
      </tr>`).join(''));
    state.page += 1;
    document.getElementById('totals').innerHTML =
      `합계 사용 <strong>${won(res.totalUsed)}</strong> · 제외 ${won(res.totalExcluded)} <span class="muted">(조건 전체 기준)</span>`;
    document.getElementById('expense-empty').classList.toggle('hidden', rows.children.length > 0);
    document.getElementById('more-btn').classList.toggle('hidden', !res.hasNext);
  } catch (e) { toastError(e); }
}

async function giveUp() {
  const ok = await confirmDialog({
    title: '챌린지를 포기할까요?',
    body: '포기하면 되돌릴 수 없어요. 순위와 통계에서 빠지고, 내일 00:00부터 다른 방에 참여할 수 있어요.',
    confirmText: '포기하기',
    danger: true,
  });
  if (!ok) return;
  try {
    const p = await api('/api/participations/give-up', { method: 'PUT' }); // P2
    toast('챌린지를 포기했어요.');
    location.href = `/room.html?roomId=${p.roomId}`;
  } catch (e) { toastError(e); }
}
