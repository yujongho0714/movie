// 정도 영상함 공용 설정 · 계산 (학부모 페이지 · 관리 페이지가 같이 씀)
// ★ 아래 계산 규칙을 바꾸면 이미 만든 학부모 계정으로 로그인이 안 돼요. 바꾸지 마세요.

export const FB_VER = '10.12.2';
export const CFG = {
  projectId: 'jungdo-attend-c2f06',
  apiKey: 'AIzaSyAGSpegv6NbN1oG2zWJw7a-44LhmjMnMFw',
  authDomain: 'jungdo-attend-c2f06.firebaseapp.com',
  storageBucket: 'jungdo-attend-c2f06.firebasestorage.app',
};
// 기본 배경음악: Pixabay 무료 음원 (Pixabay 콘텐츠 라이선스 · 상업 이용 가능 · 출처 표시 필요 없음)
// 관리 페이지를 열면 영상함 저장 공간(music/)으로 자동 복사해 두고, 그 전에는 Pixabay 주소에서 바로 틀어요.
export const BGM = [
  { title: "Champion's Riff", by: 'Rains766', url: 'https://cdn.pixabay.com/download/audio/2025/06/04/audio_006b741f2d.mp3', page: 'https://pixabay.com/music/-353928/' },
  { title: 'Strike Mode', by: 'Rains766', url: 'https://cdn.pixabay.com/download/audio/2025/06/04/audio_d149c69ea9.mp3', page: 'https://pixabay.com/music/-353930/' },
  { title: 'Shine Forward', by: 'Rains766', url: 'https://cdn.pixabay.com/download/audio/2025/06/12/audio_04a2db9015.mp3', page: 'https://pixabay.com/music/-358921/' },
  { title: 'Energetic Action Sport', by: 'AlexGrohl', url: 'https://cdn.pixabay.com/download/audio/2026/03/12/audio_bea8e8877a.mp3', page: 'https://pixabay.com/music/-500409/' },
  { title: 'Upbeat Energetic Rock', by: 'Kulakovka', url: 'https://cdn.pixabay.com/download/audio/2026/10/04/audio_46874f005e.mp3', page: 'https://pixabay.com/music/-614902/' },
  { title: 'Uplifting Action Sport Energetic Rock', by: 'ikoliks', url: 'https://cdn.pixabay.com/download/audio/2026/10/11/audio_8ffd879474.mp3', page: 'https://pixabay.com/music/-619094/' },
];
export const bgmFile = (b) => 'pixabay_' + b.title.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_|_$/g, '') + '.mp3';

export const KINDS = { tkd: '태권도', rope: '줄넘기', exam: '심사', class: '수업', short: '쇼츠', etc: '기타' };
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

// 12/7 다음 심사 대상: 1품 1급·2품 1급·3품 1급·빨검띠 → 다음 국기원 심사(3·6·9·12월), 줄넘기 1급·주니어 → 다음 달 주니어 심사
export const isKukki = (b) => /[123]\s*품\s*1\s*급/.test(String(b || '')) || /빨검|빨간\s*검정/.test(String(b || ''));
export const isJunior = (j) => /^1급$|주니어/.test(String(j || '').trim());
export function nextKukki(d = new Date()) { const m = d.getMonth() + 1, n = [3, 6, 9, 12].find((x) => x > m); return n ? `${d.getFullYear()}-${String(n).padStart(2, '0')}` : `${d.getFullYear() + 1}-03`; }
export function nextMonth(d = new Date()) { const x = new Date(d.getFullYear(), d.getMonth() + 1, 1); return `${x.getFullYear()}-${String(x.getMonth() + 1).padStart(2, '0')}`; }
export function examTarget(belt, jump, d = new Date()) {
  const t = [];
  if (isKukki(belt)) t.push(nextKukki(d) + ' 국기원');
  if (isJunior(jump)) t.push(nextMonth(d) + ' 주니어');
  return t.join(', ');
}
export const targetText = (t) => String(t || '').split(', ').filter(Boolean).map((x) => { const [ym, k] = x.split(' '); return `${+ym.slice(5)}월 ${k === '국기원' ? '국기원 심사' : '줄넘기 주니어 심사'} 대상`; }).join(' · ');

export const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
export const inApp = () => /BAND|KAKAOTALK|NAVER|Instagram|FBAN|FBAV|Line\//i.test(navigator.userAgent);
export const isAndroid = () => /Android/i.test(navigator.userAgent);
export function openInChrome() {
  const u = location.href.replace(/^https?:\/\//, '');
  if (isAndroid()) location.href = `intent://${u}#Intent;scheme=https;package=com.android.chrome;end`;
}
