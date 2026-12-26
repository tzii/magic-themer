// Magic Themer — project site interactions. No dependencies, no tracking.

const motionMQ = matchMedia('(prefers-reduced-motion: reduce)');
const darkMQ = matchMedia('(prefers-color-scheme: dark)');
const isReduced = () => motionMQ.matches;
const $ = (s, el = document) => el.querySelector(s);
const $$ = (s, el = document) => [...el.querySelectorAll(s)];
const NS = 'http://www.w3.org/2000/svg';

function isDarkTheme() {
  const t = document.documentElement.dataset.theme;
  return t ? t === 'dark' : darkMQ.matches;
}

function makeSvg(id, cls) {
  const svg = document.createElementNS(NS, 'svg');
  svg.setAttribute('class', cls);
  svg.setAttribute('aria-hidden', 'true');
  const use = document.createElementNS(NS, 'use');
  use.setAttribute('href', id);
  svg.append(use);
  return svg;
}

/* Theme toggle, aria-label & <meta name="theme-color"> sync */
{
  const btn = $('#theme-toggle');
  const meta = $('#theme-color');
  const root = document.documentElement;
  const syncThemeMeta = () => {
    const dark = isDarkTheme();
    if (meta) meta.content = dark ? '#0c1c1d' : '#f3f7ea';
    btn.setAttribute('aria-label', dark ? 'Switch to light theme' : 'Switch to dark theme');
  };
  btn.hidden = false;
  syncThemeMeta();
  darkMQ.addEventListener('change', () => { if (!root.dataset.theme) syncThemeMeta(); });
  btn.addEventListener('click', () => {
    root.dataset.theme = isDarkTheme() ? 'light' : 'dark';
    try { localStorage.setItem('magic-themer-theme', root.dataset.theme); } catch {}
    syncThemeMeta();
  });
}

/* Header border on scroll */
{
  const header = $('.site-header');
  let ticking = false;
  const update = () => {
    ticking = false;
    header.classList.toggle('is-stuck', scrollY > 8);
  };
  addEventListener('scroll', () => { if (!ticking) { ticking = true; requestAnimationFrame(update); } }, { passive: true });
  update();
}

/* Real HONOR Magic V5 Before & After wipe slider */
{
  const compare = $('#compare');
  const range = $('#cmp-range');
  if (compare && range) {
    const presets = $$('.cmp-btns [data-cmp]');
    let animId = 0;

    const setPos = (val) => {
      const clamped = Math.max(0, Math.min(100, val));
      compare.style.setProperty('--pos', `${clamped.toFixed(2)}%`);
      range.value = String(Math.round(clamped));
      compare.dataset.hideL = String(clamped < 22);
      compare.dataset.hideR = String(clamped > 78);
      presets.forEach((b) => {
        const target = Number(b.dataset.cmp);
        b.setAttribute('aria-pressed', String(Math.abs(clamped - target) <= 3));
      });
    };

    const glideTo = (target, ms = 320) => {
      cancelAnimationFrame(animId);
      const current = parseFloat(compare.style.getPropertyValue('--pos'));
      const start = Number.isFinite(current) ? current : Number(range.value);
      if (isReduced() || ms <= 0) {
        setPos(target);
        return;
      }
      const t0 = performance.now();
      const step = (now) => {
        const p = Math.min(1, (now - t0) / ms);
        const ease = 1 - Math.pow(1 - p, 3);
        setPos(start + (target - start) * ease);
        if (p < 1) animId = requestAnimationFrame(step);
      };
      animId = requestAnimationFrame(step);
    };

    range.addEventListener('pointerdown', () => { cancelAnimationFrame(animId); compare.classList.add('dragging'); });
    addEventListener('pointerup', () => compare.classList.remove('dragging'));
    addEventListener('pointercancel', () => compare.classList.remove('dragging'));
    range.addEventListener('input', () => {
      cancelAnimationFrame(animId);
      setPos(Number(range.value));
    });
    presets.forEach((b) => b.addEventListener('click', () => glideTo(Number(b.dataset.cmp))));
    setPos(50);
  }
}

/* Step 2 interactive 3-screen real-app stepper */
{
  const stepper = $('#stepper');
  if (stepper) {
    const pills = $$('.step-pills button[data-go]', stepper);
    const hotspots = $$('.hotspot', stepper);
    let idx = 0;

    const setStep = (next) => {
      idx = ((next % 3) + 3) % 3;
      stepper.dataset.step = String(idx);
      pills.forEach((p) => p.setAttribute('aria-pressed', String(Number(p.dataset.go) === idx)));
      hotspots.forEach((h) => {
        if (h.tagName === 'BUTTON') h.disabled = Number(h.dataset.on) !== idx;
      });
    };

    setStep(0);
    hotspots.forEach((h) => {
      if (h.tagName !== 'BUTTON') return;
      h.addEventListener('click', (e) => {
        e.stopPropagation();
        setStep(Number(h.dataset.on) + 1);
        pills[idx]?.focus({ preventScroll: true });
      });
    });
    pills.forEach((p) => p.addEventListener('click', () => setStep(Number(p.dataset.go))));
  }
}

/* Foldable light/dark toggle */
{
  const fold = $('#fold');
  const toggle = $('#fold-toggle');
  if (fold && toggle) {
    const label = $('span', toggle);
    let open = false;
    toggle.addEventListener('click', () => {
      open = !open;
      fold.dataset.open = String(open);
      toggle.setAttribute('aria-pressed', String(open));
      if (label) label.textContent = open ? 'Show cover light view' : 'Show unfolded dark view';
    });
  }
}

/* Tap-to-zoom native <dialog> lightbox on every real screenshot */
{
  const dialog = $('#lightbox');
  const lbImg = $('#lb-img');
  const lbCap = $('#lb-cap');
  const prevBtn = $('#lb-prev');
  const nextBtn = $('#lb-next');
  const closeBtn = $('#lb-close');

  if (dialog && lbImg && lbCap) {
    const zoomImgs = $$('img[data-zoom]');
    const items = [];
    const indexBySrc = new Map();

    for (const img of zoomImgs) {
      const key = img.getAttribute('src');
      if (!indexBySrc.has(key)) {
        indexBySrc.set(key, items.length);
        items.push({ src: key, alt: img.alt, cap: img.alt });
      }
    }

    let current = 0;
    let opener = null;

    const show = (i) => {
      current = ((i % items.length) + items.length) % items.length;
      const item = items[current];
      lbImg.src = item.src;
      lbImg.alt = item.alt;
      lbCap.textContent = item.cap;
    };

    const openFor = (img, trigger) => {
      const idx = indexBySrc.get(img.getAttribute('src'));
      if (idx == null) return;
      opener = trigger || img;
      show(idx);
      if (!dialog.open) dialog.showModal();
      closeBtn.focus();
    };

    zoomImgs.forEach((img) => {
      img.addEventListener('click', () => openFor(img, img));
    });

    const cmpZoom = $('#cmp-zoom');
    if (cmpZoom) {
      cmpZoom.addEventListener('click', () => {
        const range = $('#cmp-range');
        const img = (range && Number(range.value) >= 50) ? $('.cmp-after') : $('.cmp-before');
        if (img) openFor(img, cmpZoom);
      });
    }

    const hosts = [...$$('.device'), $('#fold')].filter(Boolean);
    for (const host of hosts) {
      if (!host.querySelector('img[data-zoom]')) continue;
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'zoom-btn';
      btn.setAttribute('aria-label', 'Zoom screenshot');
      btn.append(makeSvg('#i-zoom', 'i'));
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        let img = host.querySelector('img[data-zoom]');
        if (host.id === 'fold') {
          img = host.dataset.open === 'true' ? $('.fold-open', host) : $('.fold-closed', host);
        } else if (host.closest('#stepper')) {
          const step = host.closest('#stepper').dataset.step || '0';
          img = $(`.frame[data-frame="${step}"]`, host) || img;
        }
        if (img) openFor(img, btn);
      });
      host.append(btn);
    }

    prevBtn.addEventListener('click', () => show(current - 1));
    nextBtn.addEventListener('click', () => show(current + 1));
    closeBtn.addEventListener('click', () => dialog.close());
    dialog.addEventListener('click', (e) => {
      if (e.target === dialog || e.target.tagName === 'FIGURE') dialog.close();
    });
    dialog.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowLeft') { e.preventDefault(); show(current - 1); }
      else if (e.key === 'ArrowRight') { e.preventDefault(); show(current + 1); }
    });
    dialog.addEventListener('close', () => {
      if (opener && opener.matches && opener.matches('button, a, [tabindex]')) opener.focus();
    });
  }
}
