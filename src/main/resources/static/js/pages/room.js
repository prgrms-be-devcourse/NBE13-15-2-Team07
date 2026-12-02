import { api, optionalLogin, getToken, goLogin } from '../api.js';
import {
  mountHeader, esc, won, fmtDate, addDays, daysUntil, param,
  PERIOD_LABEL, PERIOD_DAYS, ROOM_STATUS, EXCLUDED_REASON,
  toast, toastError, confirmDialog, findMyParticipation,
} from '../ui.js';

const page = document.getElementById('room-page');
const roomId = param('roomId');

await optionalLogin();
mountHeader('rooms');

if (!roomId) {
  page.innerHTML = '<div class="empty"><strong>방 번호가 없어요.</strong><a class="btn btn-ghost" href="/rooms.html">챌린지 찾기</a></div>';
} else {
  load();
}

async function load() {
  let room;
  try {
    room = await api(`/api/rooms/${encodeURIComponent(roomId)}`, { login: false }); // R4
  } catch (e) {
    if (e.code === 'NOT_ROOM_MEMBER') {
      page.innerHTML = `<div class="empty"><strong style="font-size:18px">비공개 방이에요</strong>
        <span class="muted">비공개 방은 참여자만 볼 수 있어요. 초대 코드로 참여해 주세요.</span>
        <a class="btn btn-primary" href="/rooms.html">초대 코드 입력하러 가기</a></div>`;
    } else {
      page.innerHTML = `<div class="empty"><strong>${esc(e.message)}</strong><a class="btn btn-ghost" href="/rooms.html">챌린지 찾기</a></div>`;
    }
    return;
  }

  let members = [];
  let me = null;
  let participationId = null;
  if (room.isMember) {
    try {
      const [list, mine] = await Promise.all([
        api(`/api/rooms/${room.roomId}/participants`), // R8
        findMyParticipation(room.roomId),
      ]);
      members = list;
      me = mine.me;
      participationId = mine.participationId;
    } catch (e) { toastError(e); }
  }

  render(room, members, me, participationId);
}

function statusLine(room) {
  if (room.status === 'RECRUITING') {
    const d = daysUntil(room.startDate);
    return d > 0 ? `시작까지 ${d}일` : '오늘 00:00에 시작해요';
  }
  if (room.status === 'IN_PROGRESS') return `종료까지 ${Math.max(0, daysUntil(room.endDate))}일 · D-${Math.max(0, daysUntil(room.endDate))}`;
  if (room.status === 'SETTLING') return '정산하고 있어요';
  if (room.status === 'SETTLED') return `${fmtDate(addDays(room.endDate, 1))} 00:01 정산 완료`;
  return '';
}

function render(room, members, me, participationId) {
  document.title = `${room.title} · 절약 챌린지`;
  const isPrivate = room.visibility === 'PRIVATE';
  const excluded = room.excludedCategories?.length ? room.excludedCategories.map((c) => c.name).join(', ') : '없음';

  const badges = `
    <span class="badge ${room.status === 'DELETED' ? 'badge-danger' : room.status === 'RECRUITING' || room.status === 'IN_PROGRESS' ? 'badge-primary' : ''}">${ROOM_STATUS[room.status] || room.status}</span>
    <span class="badge">${isPrivate ? '비공개' : '공개'}</span>
    ${room.isMember ? '<span class="badge badge-outline">참여 중</span>' : ''}
    <span class="small muted">${statusLine(room)}</span>`;

  const participants = room.isMember
    ? `<ul style="margin:0;padding:0;list-style:none;display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:8px">
        ${members.map((m) => `
          <li style="display:flex;align-items:center;gap:12px;padding:10px 12px;border:1px solid var(--line);border-radius:10px">
            <span aria-hidden="true" style="width:36px;height:36px;border-radius:50%;background:${me && m.userId === me.userId ? 'var(--primary)' : '#e6e8eb'};color:${me && m.userId === me.userId ? '#fff' : 'inherit'};display:flex;align-items:center;justify-content:center;font-weight:700">${esc((m.nickname || '?').charAt(0))}</span>
            <span style="flex:1">${esc(m.nickname)}</span>
            <span class="small muted">${m.isCreator ? '만든 사람' : ''}${me && m.userId === me.userId ? (m.isCreator ? ' · 나' : '나') : ''}</span>
          </li>`).join('')}
       </ul>
       <span class="small muted">닉네임만 공개돼요. 다른 사람의 지출은 볼 수 없어요.</span>`
    : `<div style="display:flex;align-items:center;gap:12px;padding:10px 12px;border:1px solid var(--line);border-radius:10px">
         <span aria-hidden="true" style="width:36px;height:36px;border-radius:50%;background:#e6e8eb;display:flex;align-items:center;justify-content:center;font-weight:700">${esc((room.creator?.nickname || '?').charAt(0))}</span>
         <span style="flex:1">${esc(room.creator?.nickname)}</span><span class="small muted">만든 사람</span>
       </div>
       <div class="empty" style="padding:28px 16px"><strong>참여하면 참여자 목록을 볼 수 있어요</strong></div>`;

  // ----- 오른쪽 카드들 -----
  const side = [];

  if (room.status === 'DELETED') {
    side.push(`<div class="notice notice-danger">인원이 모자라 취소된 방이에요. 순위와 결과는 없어요.</div>`);
  }

  if (room.isMember && room.status !== 'DELETED') {
    side.push(`
      <section class="card">
        <strong>내 챌린지</strong>
        ${room.status === 'RECRUITING'
          ? '<span class="small muted">챌린지가 시작되면 지출 내역을 볼 수 있어요.</span>' : ''}
        ${room.status === 'IN_PROGRESS' && participationId
          ? `<a class="btn btn-primary" href="/dashboard.html?participationId=${participationId}">지출 내역</a>` : ''}
        ${(room.status === 'IN_PROGRESS' || room.status === 'SETTLED') && !participationId
          ? '<span class="small muted">참여 정보를 찾지 못했어요.</span>' : ''}
        ${room.status === 'SETTLED' && participationId
          ? `<button type="button" class="btn btn-ghost" id="open-result">결과 보기</button>` : ''}
      </section>`);
  }

  if (room.isMember && isPrivate && room.inviteCode) {
    side.push(`
      <section class="card card-dark">
        <span class="small muted">초대 코드</span>
        <strong class="input-mono" style="font-size:30px;letter-spacing:4px">${esc(room.inviteCode)}</strong>
        <button type="button" class="btn btn-ghost" id="copy-code">코드 복사</button>
        <span class="small muted">참여자 누구나 이 코드로 친구를 초대할 수 있어요. 코드는 바뀌지 않아요.</span>
      </section>`);
  }

  if (!room.isMember && room.status === 'RECRUITING') {
    const left = room.maxMembers - room.memberCount;
    side.push(`
      <section class="card">
        <strong style="font-size:18px">이 챌린지에 참여할까요?</strong>
        <span class="muted small">남은 자리 ${left}명 · ${fmtDate(room.startDate)} 00:00 시작</span>
        <button type="button" class="btn btn-primary" id="join-btn" ${left <= 0 ? 'disabled' : ''}>${left <= 0 ? '정원이 찼어요' : '참여하기'}</button>
      </section>
      <section class="notice">
        <strong>참여 전에 확인해 주세요</strong>
        <ul style="margin:6px 0 0;padding-left:18px">
          <li>결제 통장이 연결되어 있어야 해요.</li>
          <li>모집 중이거나 진행 중인 방은 하나만 참여할 수 있어요.</li>
          <li>시작한 뒤에는 새로 참여할 수 없어요.</li>
        </ul>
      </section>`);
  } else if (!room.isMember && room.status !== 'DELETED') {
    side.push('<div class="notice">모집이 끝난 방이에요.</div>');
  }

  if (room.isMember && room.status === 'RECRUITING') {
    side.push(`
      <section class="card">
        <button type="button" class="btn btn-ghost" id="leave-btn">참여 취소</button>
        <span class="small muted">취소하면 내일 00:00부터 다른 방에 참여할 수 있어요. 참여자가 모두 나가면 방은 자동으로 삭제돼요.</span>
      </section>`);
  }

  page.innerHTML = `
    <div style="display:flex;flex-direction:column;gap:10px">
      <div class="badges">${badges}</div>
      <h1 style="font-size:30px">${esc(room.title)}</h1>
    </div>
    <div class="two-col">
      <div class="main-col">
        <section class="card">
          <div class="stats">
            <div class="stat"><span>기간</span><strong>${PERIOD_LABEL[room.periodType]} (${PERIOD_DAYS[room.periodType]}일)</strong></div>
            <div class="stat"><span>상한선</span><strong>${won(room.budgetLimit)}</strong></div>
            <div class="stat"><span>일정</span><strong>${fmtDate(room.startDate)} ~ ${fmtDate(room.endDate)}</strong></div>
            <div class="stat"><span>인원</span><strong>${room.memberCount} / ${room.maxMembers}명</strong></div>
            <div class="stat"><span>제외 카테고리</span><strong>${esc(excluded)}</strong></div>
            <div class="stat"><span>정산</span><strong>${fmtDate(addDays(room.endDate, 1))} 00:01</strong></div>
          </div>
        </section>
        <section class="card">
          <h2 style="font-size:18px">참여자 ${room.memberCount}명</h2>
          ${participants}
        </section>
      </div>
      <aside class="side-col">${side.join('')}</aside>
    </div>`;

  bind(room, participationId);
}

function bind(room, participationId) {
  document.getElementById('copy-code')?.addEventListener('click', async () => {
    try { await navigator.clipboard.writeText(room.inviteCode); toast('초대 코드를 복사했어요.'); }
    catch (_) { toast('복사하지 못했어요. 코드를 직접 선택해 주세요.', 'error'); }
  });

  document.getElementById('join-btn')?.addEventListener('click', async () => {
    if (!getToken()) { goLogin(); return; }
    try {
      await api('/api/rooms/participants', { method: 'POST', body: { roomId: room.roomId } }); // R6
      toast('챌린지에 참여했어요.');
      load();
    } catch (e) { toastError(e); }
  });

  document.getElementById('leave-btn')?.addEventListener('click', async () => {
    const ok = await confirmDialog({
      title: '참여를 취소할까요?',
      body: '취소하면 내일 00:00부터 다른 방에 참여할 수 있어요.',
      confirmText: '참여 취소',
      danger: true,
    });
    if (!ok) return;
    try {
      await api(`/api/rooms/${room.roomId}/participants/me`, { method: 'DELETE' }); // R7
      toast('참여를 취소했어요.');
      location.href = '/rooms.html';
    } catch (e) { toastError(e); }
  });

  document.getElementById('open-result')?.addEventListener('click', () => openResult(room, participationId));
}

// ----- 결과 요약 팝업 (S1) -----
const dialog = document.getElementById('result-dialog');
dialog.querySelector('[data-close]').addEventListener('click', () => dialog.close());

async function openResult(room, participationId) {
  try {
    const r = await api(`/api/participations/me/results/${participationId}`); // S1
    document.getElementById('result-settled').textContent = `${fmtDate(addDays(room.endDate, 1))} 00:01 정산 완료`;
    document.getElementById('result-body').innerHTML = `
      <div class="card card-dark" style="gap:6px">
        <span class="small muted">내 순위</span>
        ${r.ranked
          ? `<div><strong style="font-size:40px">${r.rank}위</strong> <span class="muted">/ ${r.rankedCount}명</span></div>`
          : `<strong style="font-size:20px">순위에 반영되지 않았어요</strong><span class="small muted">${esc(EXCLUDED_REASON[r.excludedReason] || '')}</span>`}
        <span>아낀 금액 <strong>${won(r.savedAmount)}</strong></span>
      </div>
      <div class="stats">
        <div class="stat"><span>내 사용액</span><strong>${won(r.usedAmount)}</strong></div>
        <div class="stat"><span>방 평균 사용액</span><strong>${won(r.group?.averageUsed)}</strong></div>
      </div>`;
    document.getElementById('result-link').href = `/result.html?participationId=${participationId}`;
    dialog.showModal();
  } catch (e) { toastError(e); }
}
