// 정도 영상함: 출결 명단 → 아이 영상함 번호(vidKey) · 학부모 계정 맞추기
// 관리 페이지와 무비 앱이 같이 써요. 출결에서 아이를 추가·퇴관하거나 번호를 바꾸면 다음에 열 때 자동으로 맞춰져요.
import { FB_VER, plainName, last4, kidKey, parentLogin, parentPass, examTarget } from './common.js';

const fbm = (m) => import(`https://www.gstatic.com/firebasejs/${FB_VER}/firebase-${m}.js`);

// 대상: 재원·휴관 (퇴관·관장/사범·예시 아이는 빼요)
// 12/21 출결번호 0714(유종호)는 원장님 실험용 → 관장이어도 학부모 계정을 만들어 둠
const isTest = (x) => String(x.attendNo || '').trim() === '0714' && ['ACTIVE', 'LEAVE'].includes(x.status || 'ACTIVE') && plainName(x.name);
const isKid = (x) => isTest(x) || (!x.demo && x.staff !== true && ['ACTIVE', 'LEAVE'].includes(x.status || 'ACTIVE') && plainName(x.name)
  && !/^(관장|부관장|사범|코치)$/.test(String(x.grade || '').trim()));

export async function loadRoster(db, F) {
  const snap = await F.getDocs(F.collection(db, 'students'));
  const every = snap.docs.map((d) => ({ id: d.id, ...d.data() })), xs = every.filter(isKid);
  // 12/21 퇴관한 아이의 번호도 '쓰는 중'으로 봐요 → 같은 이름 새 원생이 예전 아이 자료(차량·결석 등)와 이어지지 않게
  const taken = {}; every.forEach((x) => { if (x.vidKey) (taken[plainName(x.name)] ||= new Set()).add(x.vidKey); });
  const groups = {};
  xs.forEach((x) => (groups[plainName(x.name)] ||= []).push(x));
  const R = [];
  for (const [plain, g] of Object.entries(groups)) {
    g.sort((a, b) => a.id.localeCompare(b.id));
    const used = new Set([...g.map((x) => x.vidKey).filter(Boolean), ...(taken[plain] || [])]);
    for (const x of g) {
      let kid = x.vidKey;
      if (!kid) {
        for (let n = 1; n <= 3; n++) { const k = await kidKey(plain, n); if (!used.has(k)) { kid = k; used.add(k); break; } }
        if (!kid) continue;
        await F.setDoc(F.doc(db, 'students', x.id), { vidKey: kid }, { merge: true });   // 이 칸 하나만 더해요 (다른 자료는 그대로)
      }
      const belt = String(x.belt || '').trim(), jump = String(x.jumpGrade || '').trim(), target = examTarget(belt, jump);
      // 다음 심사 대상(국기원 3·6·9·12월 / 줄넘기 주니어 다음 달)을 원생 정보에 저장 → 출결·심사 앱에서도 같이 봐요 (바뀐 아이만)
      if ((x.examTarget || '') !== target) await F.setDoc(F.doc(db, 'students', x.id), { examTarget: target }, { merge: true });
      R.push({ id: x.id, name: x.name, plain, kid, phones: [...new Set((x.phones || []).map(last4).filter(Boolean))], belt, jump, target });
    }
  }
  return R.sort((a, b) => a.name.localeCompare(b.name, 'ko'));
}

let running = null;
/**
 * opts: { app, db, F, log(text), pct(0~100), auto(true면 조용히) }
 * 결과: { kids, accounts, made, gone, left, blocked }
 */
export function vaultSync(opts) {
  if (running) return running;
  running = run(opts).finally(() => { running = null; });
  return running;
}

async function run({ app, db, F, log = () => {}, pct = () => {} }) {
  const [{ initializeApp, getApps }, A] = await Promise.all([fbm('app'), fbm('auth')]);
  const app2 = getApps().find((a) => a.name === 'vault-parents') || initializeApp(app.options, 'vault-parents');
  const auth2 = A.getAuth(app2);
  await A.setPersistence(auth2, A.inMemoryPersistence).catch(() => {});

  const R = await loadRoster(db, F);
  const want = {};
  for (const k of R) for (const d4 of k.phones) want[await parentLogin(k.kid, d4)] = { sid: k.id, kid: k.kid, d4, name: k.name };
  const STATE = F.doc(db, 'vault', 'accounts');
  const s = await F.getDoc(STATE);
  const have = (s.exists() && s.data().list) || {};
  const add = Object.keys(want).filter((e) => !have[e]), del = Object.keys(have).filter((e) => !want[e]);
  const old = Object.keys((s.exists() && s.data().gone) || {}).filter((e) => !want[e] && !have[e]);
  const total = add.length + del.length + old.length;
  let done = 0, made = 0, gone = 0, blocked = false;
  const step = () => { done++; pct(Math.round(done / (total || 1) * 100)); };
  pct(total ? 0 : 100);

  // 없어진 번호는 목록에서 먼저 빼요 → 계정 지우기가 늦어져도 바로 못 들어와요. 다 못 지운 계정은 gone 목록에 남겨 다음에 이어서 지워요
  const wait = { ...((s.exists() && s.data().gone) || {}) };
  for (const e of Object.keys(want)) delete wait[e];
  if (del.length) { for (const e of del) { wait[e] = have[e]; delete have[e]; } await F.setDoc(STATE, { list: have, gone: wait, at: Date.now() }); }
  for (const e of add) {
    const w = want[e];
    try { await A.createUserWithEmailAndPassword(auth2, e, parentPass(w.kid, w.d4)); made++; }
    catch (er) {
      if (/too-many/.test(er.code || '')) { blocked = true; break; }
      if (er.code !== 'auth/email-already-in-use') { log(`${w.name} ${w.d4}: ${er.code || er.message}`); step(); continue; }
      // 12/23 이미 있는 계정: 도장이 만든 비밀번호로 열리는지 확인하고, 안 열리면 목록에 넣지 않아요 (남이 먼저 만들어 둔 계정 막기)
      try { await A.signInWithEmailAndPassword(auth2, e, parentPass(w.kid, w.d4)); }
      catch (e2) {
        if (/too-many/.test(e2.code || '')) { blocked = true; break; }
        log(`${w.name} ${w.d4}: 도장이 만들지 않은 계정이 이미 있어서 넣지 않았어요 (${e2.code || e2.message})`); step(); continue;
      }
    }
    await A.signOut(auth2).catch(() => {});
    have[e] = w; step();
    if (done % 10 === 0) await F.setDoc(STATE, { list: have, gone: wait, at: Date.now() });
  }
  for (const e of Object.keys(wait)) {
    if (blocked) break;
    const w = wait[e];
    try { const c = await A.signInWithEmailAndPassword(auth2, e, parentPass(w.kid, w.d4)); await A.deleteUser(c.user); gone++; }
    catch (er) {
      if (/too-many/.test(er.code || '')) { blocked = true; break; }
      if (!/user-not-found|invalid-credential|invalid-login/.test(er.code || '')) { log(`${w.name} 계정 지우기 실패: ${er.code || er.message}`); step(); continue; }
    }
    delete wait[e]; step();
  }
  if (total) await F.setDoc(STATE, { list: have, gone: wait, at: Date.now() });
  // 학부모님이 볼 띠·줄넘기 급수: 아이 영상함 폴더에 작은 정보 파일로 (바뀐 아이만)
  let info = 0;
  try {
    const S = await fbm('storage'), st = S.getStorage(app), IREF = F.doc(db, 'vault', 'info');
    const old = ((await F.getDoc(IREF)).data() || {}).sig || {}, sig = { ...old };
    for (const k of R) {
      const v = `${k.belt}|${k.jump}|${k.target}`;
      if (old[k.kid] === v) continue;
      await S.uploadString(S.ref(st, `videos/${k.kid}/info`), '', 'raw', { contentType: 'text/plain', customMetadata: { belt: k.belt, jump: k.jump, next: k.target, at: String(Date.now()) } });
      sig[k.kid] = v; info++;
    }
    if (info) await F.setDoc(IREF, { sig, at: Date.now() });
  } catch (e) { log('띠·급수 정보 올리기 실패: ' + (e.code || e.message)); }
  const left = Object.keys(want).filter((e) => !have[e]).length + Object.keys(have).filter((e) => !want[e]).length;
  return { kids: R, noPhone: R.filter((k) => !k.phones.length).map((k) => k.name), accounts: Object.keys(have).length, info, add: add.length, del: del.length, made, gone, left, blocked };
}
