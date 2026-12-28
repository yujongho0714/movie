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
    F.addDoc(F.collection(db, 'vaultLog'), { pid: u.email.split('@')[0], k, n: String(n).slice(0, 120), dev, ua: navigator.userAgent.slice(0, 200), at: F.serverTimestamp() }).catch((e) => console.log('log', e.code || e));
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
