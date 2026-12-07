// 정도 영상함 공용 설정 · 계산 (학부모 페이지 · 관리 페이지가 같이 씀)
// ★ 아래 계산 규칙을 바꾸면 이미 만든 학부모 계정으로 로그인이 안 돼요. 바꾸지 마세요.

export const FB_VER = '10.12.2';
export const CFG = {
  projectId: 'jungdo-attend-c2f06',
  apiKey: 'AIzaSyAGSpegv6NbN1oG2zWJw7a-44LhmjMnMFw',
  authDomain: 'jungdo-attend-c2f06.firebaseapp.com',
  storageBucket: 'jungdo-attend-c2f06.firebasestorage.app',
};
export const KINDS = { tkd: '태권도', rope: '줄넘기', class: '수업', etc: '기타' };
export const KIND_OF = { '태권도': 'tkd', '줄넘기': 'rope', '수업': 'class' };

export const fb = (m) => import(`https://www.gstatic.com/firebasejs/${FB_VER}/firebase-${m}.js`);

// 이름에서 괄호·띄어쓰기 빼기: "김시우(유치부)" → "김시우"
export const plainName = (n) => String(n || '').replace(/\([^)]*\)/g, '').replace(/\s+/g, '').trim();
export const last4 = (p) => { const d = String(p || '').replace(/\D/g, ''); return d.length >= 4 ? d.slice(-4) : ''; };

export async function sha(s) {
  const b = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(s));
  return [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, '0')).join('');
}
// 아이 영상 폴더 이름: 같은 이름이 둘이면 두 번째 아이는 n=2
export async function kidKey(plain, n) { return (await sha('jungdo2|' + plain + (n > 1 ? '|' + n : ''))).slice(0, 20); }
export async function parentLogin(kid, d4) { return kid + '-' + (await sha('p|' + d4)).slice(0, 8) + '@jungdo.parent'; }
export const parentPass = (kid, d4) => 'jd2!' + d4 + '!' + kid.slice(0, 6);

export const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
export const inApp = () => /BAND|KAKAOTALK|NAVER|Instagram|FBAN|FBAV|Line\//i.test(navigator.userAgent);
export const isAndroid = () => /Android/i.test(navigator.userAgent);
export function openInChrome() {
  const u = location.href.replace(/^https?:\/\//, '');
  if (isAndroid()) location.href = `intent://${u}#Intent;scheme=https;package=com.android.chrome;end`;
}
