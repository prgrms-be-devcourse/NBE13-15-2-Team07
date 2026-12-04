import { api } from './api.js';

// 백엔드 경로가 /api/users/me/Tier(대문자)라서 그대로 맞춤. 소문자로 바꾸면 여기만 고치면 된다.
export const TIER_PATH = '/api/users/me/Tier';

// 백엔드 TierResponse에 nextTier, nextTierScore가 없을 때만 쓰는 기준점 (Tier enum과 같은 값)
const FALLBACK = [
  { name: 'BRONZE', min: 0 },
  { name: 'SILVER', min: 30 },
  { name: 'GOLD', min: 90 },
  { name: 'PLATINUM', min: 150 },
];

/**
 * GET /api/users/me/Tier
 * 응답 키가 Tier(대문자)든 tier(소문자)든 같은 모양으로 바꿔서 돌려준다.
 * @returns {{ score, tier, nextTier, nextTierScore, currentMin, progress }}
 */
export async function fetchTier() {
  const res = await api(TIER_PATH);
  const score = Number(res.score ?? 0);
  const tier = res.tier ?? res.Tier; // 티어 판단은 백엔드 값을 그대로 쓴다

  const idx = Math.max(0, FALLBACK.findIndex((t) => t.name === tier));
  const nextTier = 'nextTier' in res ? res.nextTier : FALLBACK[idx + 1]?.name ?? null;
  const nextTierScore = 'nextTierScore' in res ? res.nextTierScore : FALLBACK[idx + 1]?.min ?? null;
  const currentMin = FALLBACK[idx].min;

  const progress = nextTierScore == null
    ? 100
    : Math.min(100, Math.max(0, Math.round(((score - currentMin) / (nextTierScore - currentMin)) * 100)));

  return { score, tier, nextTier, nextTierScore, currentMin, progress };
}
