import { api, requireLogin, setToken } from '../api.js';
import {
  mountHeader, esc, won, fmtDate, PERIOD_LABEL, PART_STATUS,
  toast, toastError, confirmDialog,
} from '../ui.js';
import { fetchTier } from '../tier.js';

const PAGE_SIZE = 10;
let status = 'ONGOING';

if (await requireLogin()) {
  mountHeader('my');
  loadProfile();
  loadTier();
  loadLink();
  loadParticipations(0);
}

// ---------- U1 프로필 · U2 닉네임 ----------
async function loadProfile() {
  const card = document.getElementById('profile-card');
  try {
    const me = await api('/api/users/me');
    card.innerHTML = `
      <div style="display:flex;align-items:center;gap:14px">
        ${me.profileImageUrl
          ? `<img src="${esc(me.profileImageUrl)}" alt="" width="56" height="56" style="border-radius:50%;object-fit:cover">`
          : `<span aria-hidden="true" style="width:56px;height:56px;border-radius:50%;background:#e6e8eb;display:flex;align-items:center;justify-content:center;font-weight:700;font-size:20px">${esc(me.nickname.charAt(0))}</span>`}
        <div><strong style="font-size:18px">${esc(me.nickname)}</strong><div class="small muted">카카오 로그인</div></div>
      </div>
      <form id="nick-form" class="field" novalidate>
        <label for="nick">닉네임 변경</label>
        <div style="display:flex;gap:8px">
          <input id="nick" class="input" value="${esc(me.nickname)}" maxlength="10" style="flex:1;min-width:0">
          <button class="btn btn-ghost" type="submit">저장</button>
        </div>
        <span class="field-error" id="nick-error"></span>
        <span class="hint">2~10자, 다른 사람과 겹칠 수 없어요.</span>
      </form>`;

    document.getElementById('nick-form').addEventListener('submit', async (e) => {
      e.preventDefault();
      const err = document.getElementById('nick-error');
      err.textContent = '';
      const nickname = document.getElementById('nick').value.trim();
      if (nickname.length < 2 || nickname.length > 10) { err.textContent = '닉네임은 2~10자로 입력해 주세요.'; return; }
      try {
        await api('/api/users/me', { method: 'PATCH', body: { nickname } });
        toast('닉네임을 바꿨어요.');
        loadProfile();
      } catch (ex) {
        err.textContent = ex.fieldErrors?.nickname || ex.message;
      }
    });
  } catch (e) { toastError(e); }
}

// ---------- 내 티어 (GET /api/users/me/Tier) ----------
async function loadTier() {
  const card = document.getElementById('tier-card');
  try {
    const t = await fetchTier();
    const next = t.nextTier
      ? `${esc(t.nextTier)}까지 ${t.nextTierScore - t.score}점 남았어요`
      : '최고 티어에 도달했어요';
    card.innerHTML = `
      <div style="display:flex;flex-direction:column;gap:2px">
        <span class="small muted">내 티어</span>
        <strong style="font-size:24px;letter-spacing:1px">${esc(t.tier)}</strong>
        <span>${t.score}점</span>
      </div>
      <div style="display:flex;flex-direction:column;gap:6px">
        <div class="progress" role="img" aria-label="${t.nextTier ? `${esc(t.nextTier)}까지 ${t.progress}% 진행` : '최고 티어'}">
          <div style="width:${t.progress}%"></div>
        </div>
        <span class="small muted">${next}</span>
      </div>`;
  } catch (e) {
    card.innerHTML = '<span class="small muted">티어를 불러오지 못했어요.</span>';
  }
}

// ---------- L2 통장 조회 · L3 해제 ----------
async function loadLink() {
  const card = document.getElementById('link-card');
  try {
    const link = await api('/api/payment-links/me');
    const n = link.fintechUseNum;
    const masked = `${n.slice(0, 4)} •••• •••• ${n.slice(-4)}`;
    card.innerHTML = `
      <strong>결제 통장</strong>
      <dl style="margin:0;display:grid;grid-template-columns:auto 1fr;gap:6px 12px;font-size:14px">
        <dt class="muted">번호</dt><dd style="margin:0" class="input-mono">${esc(masked)}</dd>
        <dt class="muted">연결일</dt><dd style="margin:0">${fmtDate(link.linkedAt.slice(0, 10))}</dd>
      </dl>
      <button type="button" class="btn btn-ghost" id="unlink-btn">연결 해제</button>
      <span class="small muted">진행 중인 챌린지가 있으면 해제할 때 순위에서 빠져요.</span>`;
    document.getElementById('unlink-btn').addEventListener('click', async () => {
      const ok = await confirmDialog({
        title: '통장 연결을 해제할까요?',
        body: '진행 중인 챌린지가 있으면 그 방 순위에서 빠져요. 새 방에 참여하려면 다시 연결해야 해요.',
        confirmText: '연결 해제',
        danger: true,
      });
      if (!ok) return;
      try {
        await api('/api/payment-links/me', { method: 'DELETE' });
        toast('통장 연결을 해제했어요.');
        loadLink();
      } catch (e) { toastError(e); }
    });
  } catch (e) {
    card.innerHTML = `
      <strong>결제 통장</strong>
      <span class="small muted">연결된 통장이 없어요. 방을 만들거나 참여하려면 먼저 연결해 주세요.</span>
      <a class="btn btn-primary" href="/link.html?next=/mypage.html">통장 연결하기</a>`;
  }
}

// ---------- U3 내 챌린지 목록 ----------
document.querySelectorAll('.tab').forEach((t) => t.addEventListener('click', () => {
  status = t.dataset.status;
  document.querySelectorAll('.tab').forEach((x) => x.setAttribute('aria-selected', String(x === t)));
  loadParticipations(0);
}));

async function loadParticipations(p) {
  try {
    const res = await api('/api/users/me/participations', { query: { status, page: p, size: PAGE_SIZE } });
    document.getElementById('part-rows').innerHTML = res.content.map((r) => {
      const href = r.status === 'COMPLETED'
        ? `/result.html?participationId=${r.participationId}`
        : `/room.html?roomId=${r.roomId}`;
      return `
        <tr>
          <td><a href="${href}" style="font-weight:500">${esc(r.roomTitle)}</a></td>
          <td class="muted">${PERIOD_LABEL[r.periodType] || ''} · ${fmtDate(r.startDate)}~${fmtDate(r.endDate)}</td>
          <td>${PART_STATUS[r.status] || r.status}</td>
          <td>${r.ranked && r.rank ? r.rank + '위' : '-'}</td>
          <td class="num" style="font-weight:700">${r.status === 'COMPLETED' ? won(r.savedAmount) : '-'}</td>
        </tr>`;
    }).join('');

    const empty = document.getElementById('part-empty');
    empty.textContent = status === 'ONGOING' ? '참여 중인 챌린지가 없어요.' : '끝난 챌린지가 아직 없어요.';
    empty.classList.toggle('hidden', res.content.length > 0);

    const pager = document.getElementById('pager');
    pager.innerHTML = res.totalPages > 1
      ? Array.from({ length: res.totalPages }, (_, i) =>
        `<button type="button" class="chip" data-page="${i}" aria-pressed="${i === res.page}" aria-label="${i + 1}페이지">${i + 1}</button>`).join('')
      : '';
    pager.onclick = (e) => {
      const b = e.target.closest('[data-page]');
      if (b) loadParticipations(Number(b.dataset.page));
    };
  } catch (e) { toastError(e); }
}

// ---------- U6 회원 탈퇴 ----------
document.getElementById('withdraw-btn').addEventListener('click', async () => {
  const ok = await confirmDialog({
    title: '탈퇴할까요?',
    body: '카카오 연결이 끊기고 로그인할 수 없게 돼요. 진행 중인 방은 포기, 시작 전 방은 참여 취소로 처리돼요.',
    confirmText: '탈퇴하기',
    danger: true,
  });
  if (!ok) return;
  try {
    await api('/api/users/me', { method: 'DELETE' });
    setToken(null);
    location.href = '/index.html';
  } catch (e) { toastError(e); }
});
