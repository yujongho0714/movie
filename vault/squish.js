/* 말랑한 버튼 (12/28 B안). 무비 앱·학부모 영상함·학부모 홈이 같은 파일을 써요.
   누르면 줄었다가 통통 튀고, 뽁 소리와 짧은 진동이 나요. 원래 기능은 건드리지 않아요.
   - <script src="squish.js" data-sound="off"> : 소리는 그 화면이 원래 쓰던 것을 씀
   - [data-sq-sound] 버튼 : 누를 때 소리 켜기/끄기 (학부모 홈과 같은 설정 jd2-sound) */
(() => {
  const OWN = (document.currentScript || {}).dataset || {};
  const SEL = 'button,a.act,.row[data-n],.row[data-kn],.row[data-vk],label.row,label.mute,label.chk,label.file,.ack,#kmedia .kc,summary';
  const SKIP = '.apbox';
  const POP = { down: .92, up: 1.06, ms: 420 }, WIDE = { down: .965, up: 1.02, ms: 380 };   // 넓은 칸은 조금만
  const calm = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
  const off = () => { try { return localStorage.getItem('jd2-sound') === 'off'; } catch (e) { return false; } };
  const size = el => el.getBoundingClientRect().width > 240 ? WIDE : POP;
  const st = document.createElement('style');
  st.textContent = '.sq-d{scale:var(--sq,.92);transition:scale .08s ease-out!important}@media (prefers-reduced-motion:reduce){.sq-d{scale:none}}' +
    '.sq-stamp{position:absolute;right:16px;top:50%;margin-top:-19px;height:38px;line-height:30px;padding:0 9px;border:4px solid #e5383b;border-radius:8px;background:#fff;color:#e5383b;font-size:19px;font-weight:900;rotate:-10deg;pointer-events:none;z-index:2}';
  document.head.append(st);

  const find = t => { const el = t && t.closest && t.closest(SEL); return el && !el.disabled && !el.matches(SKIP) ? el : null; };
  const anim = (el, k, o) => { try { return el.animate(k, o); } catch (e) { return null; } };
  function bounce(el) {
    if (calm()) return; const s = size(el);
    anim(el, [{ scale: s.down, easing: 'ease-out' }, { scale: s.up, offset: .4, easing: 'ease-in-out' }, { scale: 1 - (s.up - 1) / 2, offset: .7, easing: 'ease-in-out' }, { scale: 1 }], { duration: s.ms });
  }
  let ac = null;
  function tone(a, b, d, type, v) {
    if (OWN.sound === 'off' || off()) return;
    try {
      ac = ac || new (window.AudioContext || window.webkitAudioContext)(); if (ac.state === 'suspended') ac.resume();
      const o = ac.createOscillator(), g = ac.createGain(), t = ac.currentTime;
      o.type = type; o.frequency.setValueAtTime(a, t); o.frequency.exponentialRampToValueAtTime(b, t + d);
      g.gain.setValueAtTime(v, t); g.gain.exponentialRampToValueAtTime(.001, t + d);
      o.connect(g).connect(ac.destination); o.start(t); o.stop(t + d);
    } catch (e) {}
  }
  const buzz = n => { try { navigator.vibrate && navigator.vibrate(n); } catch (e) {} };

  let held = null;
  const free = () => { if (held) { held.classList.remove('sq-d'); held = null; } };
  document.addEventListener('pointerdown', e => { free(); const el = find(e.target); if (!el) return; held = el; el.style.setProperty('--sq', size(el).down); el.classList.add('sq-d'); }, { passive: true, capture: true });
  ['pointerup', 'pointercancel'].forEach(n => document.addEventListener(n, free, { passive: true, capture: true }));
  addEventListener('blur', free);

  let last = 0;
  document.addEventListener('click', e => {
    const el = find(e.target); if (!el) return;
    const now = performance.now(); if (now - last < 40) return; last = now;   // label 안 체크칸은 click 이 두 번 와요
    tone(260, 520, .09, 'sine', .25); buzz(10);
    const x = e.clientX, y = e.clientY, tag = el.tagName, list = el.dataset.n || el.dataset.kn || el.dataset.vk, text = el.textContent;
    requestAnimationFrame(() => {
      if (el.isConnected) return bounce(el);
      // 누르자마자 목록을 새로 그리는 화면: 같은 자리에 새로 생긴 같은 칸을 튕겨 줘요
      const n = (x || y) && find(document.elementFromPoint(x, y)); if (!n || n.tagName !== tag) return;
      if ((n.dataset.n || n.dataset.kn || n.dataset.vk) === list && (list || n.textContent.slice(0, 2) === text.slice(0, 2))) bounce(n);
    });
  }, true);

  // 숫자가 바뀌면 통 하고 커졌다 돌아오기
  const watch = el => { if (!el) return; let was = el.textContent; el.style.display = 'inline-block';
    new MutationObserver(() => { if (el.textContent === was) return; was = el.textContent; if (!calm()) anim(el, [{ scale: 1.35 }, { scale: .96, offset: .6 }, { scale: 1 }], { duration: 280, easing: 'ease-out' }); }).observe(el, { childList: true, characterData: true, subtree: true }); };

  // 합격 도장: 저장이 끝난 칸에만 찍고, 잠시 뒤 사라져요
  function stamp(els, word) {
    [...els].filter(el => { const r = el.getBoundingClientRect(); return r.width && r.bottom > 0 && r.top < innerHeight; }).slice(0, 12).forEach((el, i) => setTimeout(() => {
      if (!el.isConnected) return;
      const s = document.createElement('span'); s.className = 'sq-stamp'; s.textContent = word || '합격'; s.setAttribute('aria-hidden', 'true');
      el.style.position = 'relative'; el.append(s); setTimeout(() => s.remove(), 1500);
      const hit = () => { tone(130, 55, .14, 'triangle', .5); buzz(18); };
      const a = !calm() && anim(s, [{ scale: 2.4, opacity: 0, easing: 'ease-in' }, { scale: 1, opacity: 1 }], { duration: 170 });
      if (a) a.onfinish = () => { hit(); anim(el, [{ translate: '-5px 0' }, { translate: '5px 0' }, { translate: '-2px 0' }, { translate: '0 0' }], { duration: 160 }); anim(s, [{ opacity: 1 }, { opacity: 0 }], { duration: 300, delay: 1000, fill: 'forwards' }); };
      else hit();
    }, i * 150));
  }
  window.SQ = { stamp };

  const ready = () => {
    document.querySelectorAll('[data-sq-count]').forEach(watch);
    const T = document.querySelectorAll('[data-sq-sound]'), name = () => T.forEach(b => b.textContent = off() ? '누를 때 소리 켜기' : '누를 때 소리 끄기');
    T.forEach(b => b.addEventListener('click', () => { try { localStorage.setItem('jd2-sound', off() ? 'on' : 'off'); } catch (e) {} name(); })); name();
  };
  document.readyState === 'loading' ? document.addEventListener('DOMContentLoaded', ready) : ready();
})();
