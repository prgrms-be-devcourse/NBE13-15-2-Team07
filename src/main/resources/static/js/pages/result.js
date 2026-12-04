import { api, requireLogin } from '../api.js';
import { mountHeader, esc, won, fmtDate, addDays, param, EXCLUDED_REASON, toastError } from '../ui.js';

const page = document.getElementById('result-page');
const pid = param('participationId');
const RANK_SIZE = 20;
let roomId = null;

if (await requireLogin()) {
  mountHeader('my');
  init();
}

async function init() {
  if (!pid) {
    page.innerHTML = '<div class="empty"><strong>어떤 결과를 볼지 알 수 없어요.</strong><a class="btn btn-ghost" href="/mypage.html">내 챌린지 목록</a></div>';
    return;
  }
  let r;
  try {
    r = await api(`/api/participations/me/results/${pid}`); // S1
  } catch (e) {
    const msg = {
      NOT_SETTLED_YET: '아직 정산 전이에요. 종료일 다음 날 00:01에 결과가 나와요.',
      ROOM_CANCELED: '인원이 모자라 취소된 방이라 결과가 없어요.',
    }[e.code] || e.message;
    page.innerHTML = `<div class="empty"><strong>${esc(msg)}</strong><a class="btn btn-ghost" href="/mypage.html">내 챌린지 목록</a></div>`;
    return;
  }
  roomId = r.roomId;
  const room = await api(`/api/rooms/${roomId}`, { login: false }).catch(() => null);
  const g = r.group || {};

  page.innerHTML = `
    <div style="display:flex;flex-direction:column;gap:8px">
      <div class="badges"><span class="badge">정산 완료</span>
        ${room ? `<span class="small muted">${fmtDate(addDays(room.endDate, 1))} 00:01 정산 · 결과는 바뀌지 않아요</span>` : ''}</div>
      <h1 style="font-size:30px">${esc(room?.title || '챌린지')} 결과</h1>
    </div>

    <div class="two-col" style="align-items:stretch">
      <section class="card card-dark" style="flex:1 1 340px">
        <span class="muted">내 순위</span>
        ${r.ranked
          ? `<div><strong style="font-size:52px">${r.rank}위</strong> <span class="muted">/ 순위 반영 ${r.rankedCount}명</span></div>`
          : `<strong style="font-size:24px">순위에 반영되지 않았어요</strong><span class="muted">${esc(EXCLUDED_REASON[r.excludedReason] || '')}</span>`}
        <div class="stats" style="border-top:1px solid #3a3f46;padding-top:12px">
          <div style="display:flex;flex-direction:column"><span class="small muted">아낀 금액</span><strong style="font-size:22px">${won(r.savedAmount)}</strong></div>
          <div style="display:flex;flex-direction:column"><span class="small muted">사용액 / 상한선</span><strong style="font-size:22px">${won(r.usedAmount)} / ${won(r.budgetLimit)}</strong></div>
        </div>
      </section>
      <section class="card main-col">
        <h2 style="font-size:18px">방 전체 통계 <span class="small muted" style="font-weight:400">(순위 반영자 사용액 기준)</span></h2>
        <div class="stats">
          <div class="stat"><span>최고</span><strong>${won(g.maxUsed)}</strong></div>
          <div class="stat"><span>최저</span><strong>${won(g.minUsed)}</strong></div>
          <div class="stat"><span>평균</span><strong>${won(g.averageUsed)}</strong></div>
          <div class="stat"><span>중앙값</span><strong>${won(g.medianUsed)}</strong></div>
        </div>
      </section>
    </div>

    <section class="card">
      <h2 style="font-size:18px">방 랭킹</h2>
      <div class="table-wrap">
        <table>
          <thead><tr><th style="width:80px">순위</th><th>닉네임</th><th class="num">아낀 금액</th></tr></thead>
          <tbody id="rank-rows"></tbody>
        </table>
      </div>
      <nav class="chips" id="pager" aria-label="랭킹 페이지" style="justify-content:center"></nav>
      <span class="small muted">동점은 공동 순위이고 다음 순위는 건너뛰어요. 닉네임과 아낀 금액만 공개돼요.</span>
    </section>`;

  loadRanking(0);
}

async function loadRanking(p) {
  try {
    const res = await api(`/api/rooms/${roomId}/ranking`, { query: { page: p, size: RANK_SIZE } }); // S2
    document.getElementById('rank-rows').innerHTML = res.content.map((e) => `
      <tr class="${e.isMe ? 'me' : ''}">
        <td style="font-weight:700">${e.rank}</td>
        <td>${esc(e.nickname)}${e.isMe ? ' (나)' : ''}</td>
        <td class="num">${won(e.savedAmount)}</td>
      </tr>`).join('') || '<tr><td colspan="3" class="muted" style="text-align:center">순위에 반영된 사람이 없어요.</td></tr>';

    const pager = document.getElementById('pager');
    pager.innerHTML = res.totalPages > 1
      ? Array.from({ length: res.totalPages }, (_, i) =>
        `<button type="button" class="chip" data-page="${i}" aria-pressed="${i === res.page}" aria-label="${i + 1}페이지">${i + 1}</button>`).join('')
      : '';
    pager.onclick = (e) => {
      const b = e.target.closest('[data-page]');
      if (b) loadRanking(Number(b.dataset.page));
    };
  } catch (e) { toastError(e); }
}
