// 12/21 학부모 영상함: 보호자 성함 등록 + 개인정보 동의 (차량·픽업 신청 화면과 같은 기록을 써요)
// 이미 동의했고 성함이 올인원에 있으면(또는 이미 적어 주셨으면) 아무것도 안 띄워요.
import { fb, esc } from './common.js';
const VER = 'v2-20261221';   // check/bus-apply.html 의 CONSENT_VER 와 같아야 해요
const PRIV = 'https://yujongho0714.github.io/check/privacy.html';

export async function ensureParent(app, auth, kid) {
  const u = auth.currentUser; if (!u || !/@jungdo\.parent$/.test(u.email || '')) return;
  const F = await fb('firestore'), db = F.getFirestore(app), pid = u.email.replace(/@jungdo\.parent$/, '');
  let consent = null, info = null, req = null;
  try {
    const [q, i, r] = await Promise.all([
      F.getDocs(F.query(F.collection(db, 'consents', pid, 'log'), F.orderBy('at', 'desc'), F.limit(1))),
      F.getDoc(F.doc(db, 'parentInfo', pid)), F.getDoc(F.doc(db, 'parentReq', pid))]);
    const last = q.docs[0] && q.docs[0].data();
    consent = last && !last.withdraw && last.ver === VER ? last : null;
    info = i.exists() ? i.data() : null; req = r.exists() ? r.data() : null;
  } catch (e) { console.log('parent-consent', e); return; }   // 읽지 못하면 영상은 그대로 보게 둬요
  const needName = !req && !(info && info.named);
  if (consent && !needName) return;

  const box = document.createElement('div');
  box.style.cssText = 'position:fixed;inset:0;z-index:9999;background:rgba(0,0,0,.72);display:flex;align-items:flex-end;justify-content:center';
  const rel = info && /어머|엄마|^모/.test(info.label || '') ? '엄마' : info && /아버|아빠|^부/.test(info.label || '') ? '아빠' : '';
  box.innerHTML = `<div style="background:#1B1817;width:100%;max-width:560px;border-radius:18px 18px 0 0;padding:20px 18px calc(18px + env(safe-area-inset-bottom));max-height:92vh;overflow:auto;font-size:15px;line-height:1.55;color:#F6F0E6">
    <div style="font-size:19px;font-weight:900;margin-bottom:6px">보호자 성함을 한 번만 알려 주세요</div>
    <div style="color:#B5AEA3;font-size:14.5px">도장 연락·차량·결석 확인에 써요. <a href="${PRIV}" target="_blank" style="color:#FFD98A;font-weight:800">개인정보 수집·이용 안내 보기</a></div>
    ${consent ? '' : `<table style="width:100%;border-collapse:collapse;margin:12px 0;font-size:14.5px">
      <tr><td style="padding:6px;border:1px solid #3A3532;background:#26221F;width:78px;font-weight:800">받는 것</td><td style="padding:6px;border:1px solid #3A3532">보호자 성함, 번호 뒤 4자리, 수련생 이름 (차량·결석·특강 신청을 하시면 그 내용도)</td></tr>
      <tr><td style="padding:6px;border:1px solid #3A3532;background:#26221F;font-weight:800">보관</td><td style="padding:6px;border:1px solid #3A3532">퇴관 후 1년 뒤 지워요</td></tr>
      <tr><td style="padding:6px;border:1px solid #3A3532;background:#26221F;font-weight:800">거부하면</td><td style="padding:6px;border:1px solid #3A3532">영상은 그대로 보실 수 있어요. 도장으로 전화 주셔도 돼요</td></tr></table>
      <label style="display:flex;gap:8px;margin:8px 0"><input type="checkbox" id="pcG" style="width:20px;height:20px"><span><b>[필수]</b> 수련생의 보호자(법정대리인)입니다.</span></label>
      <label style="display:flex;gap:8px;margin:8px 0"><input type="checkbox" id="pcA" style="width:20px;height:20px"><span><b>[필수]</b> 위 개인정보 수집·이용에 동의합니다.</span></label>`}
    ${needName ? `<div style="display:flex;gap:8px;margin-top:12px"><select id="pcR" style="font:inherit;padding:11px;border:1px solid #4A4440;border-radius:10px;background:#0E0C0B;color:#F6F0E6">${['엄마', '아빠', '할머니', '할아버지', '기타'].map((x) => `<option${x === rel ? ' selected' : ''}>${x}</option>`).join('')}</select>
      <input id="pcN" maxlength="20" placeholder="성함 (예: 홍길순)" style="flex:1;min-width:0;font:inherit;padding:11px;border:1px solid #4A4440;border-radius:10px;background:#0E0C0B;color:#F6F0E6"></div>` : ''}
    <div id="pcM" style="color:#FF8E88;font-size:14.5px;min-height:20px;margin-top:6px"></div>
    <button id="pcOk" style="display:block;width:100%;border:0;border-radius:14px;padding:15px;font:inherit;font-size:17px;font-weight:900;background:#C4202B;color:#fff">${consent ? '저장' : '동의하고 저장'}</button>
    <button id="pcLater" style="display:block;width:100%;border:0;background:none;color:#B5AEA3;font:inherit;padding:12px;margin-top:4px">다음에 할게요</button></div>`;
  document.body.appendChild(box);
  const $ = (id) => box.querySelector('#' + id), msg = (t) => { $('pcM').textContent = t; };
  $('pcLater').onclick = () => box.remove();
  $('pcOk').onclick = async () => {
    if (!consent && !($('pcG').checked && $('pcA').checked)) return msg('필수 두 칸에 체크해 주세요');
    const name = needName ? $('pcN').value.replace(/\s+/g, '').trim() : '';
    if (needName && (name.length < 2 || name.length > 20)) return msg('보호자 성함을 적어 주세요');
    $('pcOk').disabled = true;
    try {
      if (!consent) await F.addDoc(F.collection(db, 'consents', pid, 'log'), { ver: VER, general: true, guardian: true, health: false, withdraw: false, at: Date.now(), kid });
      if (needName) await F.setDoc(F.doc(db, 'parentReq', pid), { kid, name, rel: $('pcR').value, at: Date.now() });
      box.remove();
    } catch (e) { $('pcOk').disabled = false; msg('저장하지 못했어요. 잠시 뒤 다시 눌러 주세요 (' + esc(e.code || e.message) + ')'); }
  };
}
