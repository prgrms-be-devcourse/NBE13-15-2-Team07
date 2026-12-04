// 우리 서버 API 호출 공통 모듈
// - 액세스 토큰은 sessionStorage에 둔다 (페이지 이동마다 메모리가 초기화되는 멀티 페이지 구조라서).
// - 리프레시 토큰은 HttpOnly 쿠키(Path=/api/auth)라서 JS에서 읽지 않고 credentials로만 보낸다.

const TOKEN_KEY = 'accessToken';

export function getToken() {
  return sessionStorage.getItem(TOKEN_KEY);
}

export function setToken(token) {
  if (token) sessionStorage.setItem(TOKEN_KEY, token);
  else sessionStorage.removeItem(TOKEN_KEY);
}

export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message || '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.');
    this.status = status;
    this.code = body?.code || 'UNKNOWN';
    this.fieldErrors = body?.fieldErrors || {};
  }
}

let refreshing = null;

// A2 토큰 재발급. 동시에 여러 요청이 401을 받아도 재발급은 한 번만 보낸다.
export function refresh() {
  if (!refreshing) {
    refreshing = fetch('/api/auth/refresh', { method: 'POST', credentials: 'include' })
      .then(async (res) => {
        if (!res.ok) { setToken(null); return false; }
        const data = await res.json();
        setToken(data.accessToken);
        return true;
      })
      .catch(() => false)
      .finally(() => { refreshing = null; });
  }
  return refreshing;
}

/**
 * @param {string} path  '/api/...'
 * @param {object} opts  method, body, query, login(로그인이 필요한 API면 true)
 */
export async function api(path, { method = 'GET', body, query, login = true, retried = false } = {}) {
  let url = path;
  if (query) {
    const qs = new URLSearchParams();
    Object.entries(query).forEach(([k, v]) => { if (v !== undefined && v !== null && v !== '') qs.append(k, v); });
    const s = qs.toString();
    if (s) url += '?' + s;
  }

  const headers = {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const token = getToken();
  if (token) headers.Authorization = 'Bearer ' + token;

  const res = await fetch(url, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
    credentials: 'include',
  });

  if (res.status === 401 && !retried) {
    const peek = await res.clone().json().catch(() => null);
    if (peek?.code !== 'USER_WITHDRAWN' && (token || login) && await refresh()) {
      return api(path, { method, body, query, login, retried: true });
    }
    // 공개 API인데 만료된 토큰 때문에 401이 났다면, 토큰 없이 한 번 더 시도한다
    if (token && !login) {
      setToken(null);
      return api(path, { method, body, query, login, retried: true });
    }
  }

  if (res.status === 204) return null;
  const data = await res.json().catch(() => null);

  if (!res.ok) {
    const err = new ApiError(res.status, data);
    if (res.status === 401 && login) goLogin();
    throw err;
  }
  return data;
}

function safeNext(next) {
  return next && next.startsWith('/') && !next.startsWith('//') ? next : null;
}

export function goLogin() {
  setToken(null);
  const next = encodeURIComponent(location.pathname + location.search);
  location.href = '/login.html?next=' + next;
}

// 로그인이 꼭 필요한 페이지: 토큰이 없으면 재발급을 시도하고, 실패하면 로그인 화면으로 보낸다.
export async function requireLogin() {
  if (getToken()) return true;
  if (await refresh()) return true;
  goLogin();
  return false;
}

// 공개 페이지: 로그인돼 있으면 토큰을 준비하고, 아니어도 그대로 진행한다.
export async function optionalLogin() {
  if (getToken()) return true;
  return refresh();
}

// 로그인 직후 이동: 통장이 없으면 연결 화면, 있으면 원래 가려던 곳(없으면 챌린지 찾기).
export async function goAfterLogin(next) {
  const target = safeNext(next) || '/rooms.html';
  try {
    await api('/api/payment-links/me');
    location.replace(target);
  } catch (e) {
    if (e.code === 'PAYMENT_LINK_NOT_FOUND' || e.status === 404) {
      location.replace('/link.html?next=' + encodeURIComponent(target));
    } else {
      location.replace(target);
    }
  }
}

export { safeNext };
