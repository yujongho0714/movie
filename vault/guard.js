// 영상함 지키기: 누가 언제 어떤 기기로 열었는지 기록 + 여러 번 틀리면 잠시 잠그기
// 기록은 쌓기만 돼요. 보기는 도장 계정만 (Firestore 규칙 vaultLog)
const get = (k) => { try { return localStorage.getItem(k); } catch (e) { return null; } };
const set = (k, v) => { try { localStorage.setItem(k, v); } catch (e) {} };
export function deviceId() {
  let d = get('jd_dev');
  if (!/^[a-z0-9]{12}$/.test(d || '')) { d = [...crypto.getRandomValues(new Uint8Array(12))].map((x) => (x % 36).toString(36)).join(''); set('jd_dev', d); }
  return d;
}
export function logger(auth, db, F) {
  const dev = deviceId();
  return (k, n = '') => {
    const u = auth.currentUser; if (!u || !/@jungdo\.parent$/.test(u.email || '')) return;
    return F.addDoc(F.collection(db, 'vaultLog'), { pid: u.email.split('@')[0], k, n: String(n).slice(0, 120), dev, ua: navigator.userAgent.slice(0, 200), at: F.serverTimestamp() }).catch((e) => console.log('log', e.code || e));
  };
}
export function tries(max = 5, min = 10) {
  const K = 'jd_try', read = () => { try { return JSON.parse(get(K)) || { n: 0, t: 0 }; } catch (e) { return { n: 0, t: 0 }; } };
  return {
    wait() { const s = read(), left = s.t + min * 60000 - Date.now(); if (s.n >= max && left > 0) return Math.ceil(left / 60000); if (s.n >= max) set(K, JSON.stringify({ n: 0, t: 0 })); return 0; },
    miss() { const s = read(); set(K, JSON.stringify({ n: s.n + 1, t: Date.now() })); },
    clear() { const n = read().n; set(K, JSON.stringify({ n: 0, t: 0 })); return n; },
  };
}
// 한 아이마다 기기 3대까지. 같은 폰은 크롬·밴드·카톡으로 번갈아 열어도 한 대로 쳐요 (화면 크기와 기종으로 알아봄)
// 30일 동안 안 쓴 기기는 저절로 빠져요. 인터넷이 끊겨 확인을 못 하면 null → 다시 눌러 달라고 안내
export const MAX_DEV = 3;
const DAY = 864e5;
export function phoneSig(ua = navigator.userAgent, s = screen, r = devicePixelRatio) {
  const os = /iPhone/.test(ua) ? 'iphone' : /iPad/.test(ua) || (/Mac/.test(ua) && navigator.maxTouchPoints > 1) ? 'ipad' : /Android/.test(ua) ? 'android' : /Windows/.test(ua) ? 'win' : /Mac/.test(ua) ? 'mac' : 'etc';
  if (/win|mac|etc/.test(os)) return '';   // 컴퓨터는 비슷한 게 많아서 한 대씩 따로 세요
  return `${os} ${Math.min(s.width, s.height)}x${Math.max(s.width, s.height)}@${Math.round(r * 10) / 10}`;
}
export function pick(old, id, sig, now) {   // 남길 기기 목록을 정함. null 이면 자리가 없음
  const d = Object.fromEntries(Object.entries(old || {}).filter(([, v]) => v && v.t > now - 30 * DAY));
  const same = d[id] ? id : (sig && Object.keys(d).find((k) => d[k].s === sig));
  if (same) { d[same] = { s: d[same].s, t: now }; return d; }
  if (Object.keys(d).length >= MAX_DEV) return null;
  d[id] = { s: sig, t: now }; return d;
}
export function deviceGate(db, F) {
  return async (kid) => {
    const ref = F.doc(db, 'vaultDev', kid), id = deviceId(), sig = phoneSig();
    const job = F.runTransaction(db, async (tx) => {
      const g = await tx.get(ref), old = g.exists() ? g.data().d || {} : {}, now = Date.now();
      const d = pick(old, id, sig, now); if (!d) return false;
      if (!old[id] || old[id].t < now - DAY / 2) tx.set(ref, { d });
      return true;
    }).catch((e) => { console.log('dev', e.code || e); return e.code === 'permission-denied' ? true : null; });   // 규칙 쪽 문제면 모두가 막히지 않게 통과
    return Promise.race([job, new Promise((r) => setTimeout(() => r(null), 12000))]);
  };
}
