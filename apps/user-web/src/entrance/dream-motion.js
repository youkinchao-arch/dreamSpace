// All measurements use the illustration's fixed 1600 × 960 coordinate system.
export function animateDream(root, signal, { home, scene, paused, jump, close }) {
  const el = id => root.querySelector('#' + id);
  const phone = matchMedia('(max-width:760px), (max-aspect-ratio: 9/10)');
  const passive = { signal, passive: true };
  const dialog = () => document.querySelector('dialog[open], .workspace-popover, [aria-modal="true"]:not(.hidden)');
  const blocked = () => !home.value || !!dialog();
  const canvas = el('dust');
  const ctx = canvas.getContext('2d');
  let ch = scene.value;
  const layers = [
    ['starLayer', -17], ['orbit', -6], ['pupil', 4], ['bow', 9],
    ['floatWhale', 12], ['cloudsFront', 18], ['lake', -4]
  ].map(([id, speed]) => [el('mm-' + id), speed]);
  let lastWheel = -1e5, lastJump = -1e5, sum = 0, sign = 0;
  window.addEventListener('wheel', e => {
    if (blocked() || e.ctrlKey || e.metaKey || e.shiftKey || Math.abs(e.deltaX) > Math.abs(e.deltaY) || !e.deltaY)
      return;
    if (document.documentElement.scrollHeight > innerHeight + 2 && ((e.deltaY > 0 && scrollY + innerHeight < document.documentElement.scrollHeight - 2) || (e.deltaY < 0 && scrollY > 1)))
      return;
    const now = performance.now(), d = Math.sign(e.deltaY), quiet = now - lastWheel > 165, reverse = d !== sign;
    lastWheel = now;
    sign = d;
    if (quiet || reverse)
      sum = 0;
    if (!reverse && ((!quiet && now - lastJump < 760) || now - lastJump < 190))
      return;
    sum += Math.abs(e.deltaY) * (e.deltaMode === 1 ? 16 : e.deltaMode === 2 ? innerHeight : 1);
    if (sum >= 30) {
      jump(scene.value + d);
      sum = 0;
      lastJump = now;
    }
  }, passive);
  let swipe = null;
  window.addEventListener('touchstart', e => {
    swipe = null;
    if (blocked() || e.touches.length !== 1 || e.target.closest('header,footer,input,dialog'))
      return;
    const p = e.touches[0];
    swipe = [p.clientX, p.clientY, scrollY];
  }, passive);
  window.addEventListener('touchend', e => {
    const a = swipe;
    swipe = null;
    if (!a || blocked() || e.touches.length || Math.abs(scrollY - a[2]) > 6)
      return;
    const p = e.changedTouches[0], dy = a[1] - p.clientY;
    if (Math.abs(dy) > 43 && Math.abs(dy) > Math.abs(a[0] - p.clientX) * 1.28)
      jump(scene.value + Math.sign(dy));
  }, passive);
  window.addEventListener('touchcancel', () => swipe = null, passive);
  window.addEventListener('keydown', e => {
    if (e.defaultPrevented || e.ctrlKey || e.metaKey || e.altKey || dialog())
      return;
    if (e.key === 'Escape') {
      if (!home.value && !e.isComposing)
        close();
      return;
    }
    if (blocked())
      return;
    const step = { ArrowDown: 1, ArrowRight: 1, PageDown: 1, ArrowUp: -1, ArrowLeft: -1, PageUp: -1 }[e.key];
    if (step) {
      e.preventDefault();
      if (!e.repeat)
        jump(scene.value + step);
    }
    else if (['Home', 'End'].includes(e.key)) {
      e.preventDefault();
      jump(e.key === 'Home' ? 0 : 2);
    }
    else if (e.key === ' ' && !e.target.closest('button, a, input, textarea, select')) {
      e.preventDefault();
      el('motion').click();
    }
  }, { signal });
  function layout() {
    const w = window.innerWidth, h = window.innerHeight, auth = !home.value, narrow = phone.matches;
    let scale = Math.min(w / 1600, h / 865), x = 0, y = 0;
    if (narrow) {
      const artH = auth ? 0 : el('copy').getBoundingClientRect().top + scrollY;
      scale = Math.min(w / 908, (Math.max(191, artH - 28)) / 838);
      x = w * .177 - scale * 700;
      if (1600 * scale + x < w)
        x = w - 1600 * scale;
      y = Math.max(28, artH - 858 * scale);
    }
    else if (auth) {
      scale = Math.min(w / 1600, h / 1080);
      x = Math.max(w * .07, w - 1600 * scale);
      y = h * .448 - 460 * scale;
    }
    else {
      x = Math.max(0, w - 1600 * scale);
      y = h * .484 - 462 * scale;
    }
    const dim = { 'art-width': scale * 1600, 'art-height': scale * 960, 'art-top': y, 'art-left': x };
    for (const [key, n] of Object.entries(dim))
      root.style.setProperty('--' + key, n + 'px');
    if (ctx)
      fitCanvas(scale);
  }
  const pointer = { x: 0, y: 0, targetX: 0, targetY: 0, at: -5000 }, fx = [];
  let frame = 0, old = 0, tick = 0, quality = 1, stale = false;
  const stars = Array.from({ length: 118 }, (_, i) => ({ x: 422 + 1150 * Math.random(), y: 90 + 649 * Math.random(), s: .46 + Math.random() * 1.38, w: i * .8154, rate: .43 + Math.random() * .9 }));
  const TAU = Math.PI * 2;
  function fitCanvas(scale) {
    const q = Math.min(1.65, Math.max(.3, scale * Math.min(2, devicePixelRatio)));
    if (quality === q && canvas.width > 300)
      return;
    quality = q;
    canvas.width = Math.round(1600 * q);
    canvas.height = Math.round(960 * q);
    ctx.setTransform(q, 0, 0, q, 0, 0);
    stale = true;
  }
  function burst(n) {
    if (paused.value || document.hidden)
      return;
    const [x, y] = [[700, 641], [808, 466], [944, 407]][n];
    for (let i = 0; i < 54; i++) {
      const angle = Math.random() * TAU, radius = (n === 2 ? 318 : 183) * (.2 + Math.random());
      fx.push({ x, y, start: tick + Math.random() * .16, life: .65 + Math.random() * .9, vx: Math.cos(angle) * radius, vy: Math.sin(angle) * radius, s: Math.random() * 2 + .7 });
    }
    if (fx.length > 160)
      fx.splice(0, fx.length - 160);
  }
  function point(x, y, r, a, color, flare = false) {
    ctx.globalAlpha = Math.min(1, Math.max(0, a));
    ctx.fillStyle = color;
    ctx.beginPath();
    ctx.arc(x, y, r, 0, TAU);
    ctx.fill();
    if (flare) {
      ctx.beginPath();
      ctx.moveTo(x, y - r * 4.4);
      ctx.quadraticCurveTo(x + r * .25, y - r * .36, x + r * 3.1, y);
      ctx.quadraticCurveTo(x + r * .25, y + r * .36, x, y + r * 4.4);
      ctx.quadraticCurveTo(x - r * .3, y + r * .32, x - r * 3.1, y);
      ctx.quadraticCurveTo(x - r * .25, y - r * .32, x, y - r * 4.4);
      ctx.fill();
    }
  }
  function draw(now, dt) {
    const p = pointer;
    if (now - p.at > 3400)
      p.targetX = p.targetY = 0;
    const rate = 1 - Math.exp(-5.35 * dt);
    if (stale || Math.abs(p.x - p.targetX) + Math.abs(p.y - p.targetY) > .001) {
      p.x += (p.targetX - p.x) * rate;
      p.y += (p.targetY - p.y) * rate;
      for (const [layer, s] of layers) {
        layer.style.translate = (p.x * s).toFixed(2) + 'px ' + (p.y * s * .72).toFixed(2) + 'px';
      }
      stale = false;
    }
    ctx.clearRect(0, 0, 1600, 960);
    const day = root.dataset.theme === 'light', gold = day ? '#a85d22' : '#ffe8ae', ice = day ? '#6a62ac' : '#d7e3ff';
    for (const s of stars) {
      const l = (Math.sin(tick * s.rate * 1.72 + s.w) + 1) * .5;
      const x = s.x + Math.sin(s.w + tick * .22) * 12 + 14 * p.x, y = s.y + Math.cos(s.w + tick * .43) * 9 + p.y * 12;
      if (x < 595 && y > 180 && y < 590)
        continue;
      if (x > 880 && x < 1250 && y > 275 && y < 575 && ch !== 2)
        continue;
      point(x, y, s.s * (.7 + l * .45), l * (day ? .52 : .92), s.w % 2 > 1 ? gold : ice, s.s > 1.64);
    }
    for (let j = 0; j < (ch === 1 ? 102 : 62); j++) {
      const u = (j * .61803 + tick * (ch === 1 ? .32 : .18)) % 1, m = j * .934, u1 = 1 - u;
      let x, y;
      if (ch === 0) {
        x = 696 + 115 * u * u + Math.sin(8 * u + m) * 36 * u1 + Math.sin(11 * u) * 29 * u1;
        y = 607 - 149 * u + Math.sin(4 * u + m) * 18 * u1;
      }
      else if (ch === 1) {
        x = 808 + Math.sin(u * 10 + m * .8) * 168 * u1 + 102 * u1 * u1;
        y = 467 + u1 * (197 + Math.cos(m + u * 10) * 176);
      }
      else {
        x = 653 + 839 * u;
        y = 627 + Math.cos(m) * 37 + 50 * Math.sin(8 * u + m * .05) - 152 * u * u;
      }
      point(x, y, 1 + (j % 9) * .17, Math.sin(u * Math.PI) * .91, j % 5 === 0 ? ice : gold, j % 17 === 0);
    }
    for (let i = fx.length - 1; i >= 0; i--) {
      const f = fx[i], a = (tick - f.start) / f.life;
      if (a < 0)
        continue;
      if (a > 1) {
        fx.splice(i, 1);
        continue;
      }
      const ease = 1 - (1 - a) ** 3;
      point(f.x + f.vx * ease, f.y + f.vy * ease - 23 * a, f.s, 1 - a, i % 2 ? gold : ice, i % 9 === 0);
    }
    ctx.globalAlpha = 1;
  }
  function loop(now) {
    frame = 0;
    if (document.hidden || paused.value || phone.matches && !home.value)
      return;
    const dt = Math.min(.06, (now - old) / 1000);
    if (now - old > 30) {
      tick += dt;
      old = now;
      draw(now, dt);
    }
    frame = requestAnimationFrame(loop);
  }
  let reveals = [];
  function refresh() {
    layout();
    cancelAnimationFrame(frame);
    const next = scene.value;
    const changed = ch !== next;
    ch = next;
    if (paused.value || changed) {
      reveals.forEach(animation => animation.cancel());
      reveals = [];
    }
    if (changed && home.value && !paused.value) {
      reveals = ['caption', 'line1', 'line2', 'description'].map((id, i) => el(id).animate([{ transform: 'translateY(13px)', opacity: 0 }, { transform: 'translateY(0)', opacity: 1 }], { delay: i * 55, duration: 565, easing: 'cubic-bezier(.18,.78,.2,1)', fill: 'backwards' }));
      burst(ch);
    }
    if (!ctx || document.hidden || (phone.matches && !home.value))
      return;
    old = performance.now();
    if (paused.value)
      draw(old, 0);
    else
      frame = requestAnimationFrame(loop);
  }
  window.addEventListener('pointermove', event => {
    if (paused.value || event.pointerType === 'touch')
      return;
    pointer.targetX = 2 * event.clientX / innerWidth - 1;
    pointer.targetY = 2 * event.clientY / innerHeight - 1;
    pointer.at = performance.now();
  }, passive);
  document.addEventListener('pointerleave', () => { pointer.targetX = pointer.targetY = 0; }, passive);
  document.addEventListener('visibilitychange', refresh, passive);
  window.addEventListener('pageshow', refresh, passive);
  window.addEventListener('resize', refresh, passive);
  signal.addEventListener('abort', () => {
    cancelAnimationFrame(frame);
    reveals.forEach(animation => animation.cancel());
  }, { once: true });
  refresh();
  return { refresh };
}
