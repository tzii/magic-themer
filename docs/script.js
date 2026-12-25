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

    const glideTo = (target, ms = 360) => {
      cancelAnimationFrame(animId);
      const start = parseFloat(compare.style.getPropertyValue('--pos')) || Number(range.value) || 50;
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

/* Interactive demo phone */
{
  const screen = $('#screen');
  const apps = $$('.app', screen);
  const buttons = $$('.packs .pack');
  const status = $('#demo-status');
  const fill = $('#meter-fill');
  const fixBtn = $('#fill-gap');
  const gaps = { mint: 'weather', candy: 'notes', night: 'music' };
  const names = { mint: 'Mint', candy: 'Candy', night: 'Midnight' };
  let pack = 'stock';
  let gapFixed = false;
  let busy = [];
  let runId = 0;

  const clearGapA11y = (app) => {
    app.classList.remove('gap');
    app.removeAttribute('tabindex');
    app.removeAttribute('role');
    app.removeAttribute('aria-label');
  };

  const markGap = (app) => {
    const label = app.querySelector('.lbl').textContent;
    app.classList.add('gap');
    app.setAttribute('tabindex', '0');
    app.setAttribute('role', 'button');
    app.setAttribute('aria-label', `Assign a suggested icon for ${label}`);
  };

  const setStyle = (app, style, delay) => new Promise((resolve) => {
    const t1 = setTimeout(() => {
      if (isReduced()) {
        app.dataset.style = style;
        return resolve();
      }
      app.classList.add('flip');
      const t2 = setTimeout(() => {
        app.dataset.style = style;
        app.classList.remove('flip');
        resolve();
      }, 120);
      busy.push(t2);
    }, delay);
    busy.push(t1);
  });

  const report = () => {
    const total = apps.length;
    if (pack === 'stock') {
      fill.style.width = '0%';
      status.textContent = 'Stock icons shown. Pick a pack to preview.';
      fixBtn.hidden = true;
      return;
    }
    const themed = gapFixed ? total : total - 1;
    fill.style.width = `${(themed / total) * 100}%`;
    const gapName = apps.find((a) => a.dataset.app === gaps[pack]).querySelector('.lbl').textContent;
    if (gapFixed) {
      status.textContent = `All ${total} of ${total} apps themed with ${names[pack]}.`;
      fixBtn.hidden = true;
    } else {
      status.textContent = `${themed} of ${total} apps themed. ${gapName} needs an icon — select it to fill the gap.`;
      fixBtn.hidden = false;
    }
  };

  const choose = async (next) => {
    const myRun = ++runId;
    busy.forEach(clearTimeout);
    busy = [];
    pack = next;
    gapFixed = false;
    screen.dataset.pack = next;
    buttons.forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.pack === next)));
    fixBtn.hidden = true;
    apps.forEach((a) => {
      clearGapA11y(a);
      a.classList.remove('flip');
    });
    status.setAttribute('aria-live', 'polite');
    status.textContent = next === 'stock' ? 'Restoring stock icons…' : `Applying ${names[next]}…`;
    await Promise.all(apps.map((a, i) => {
      const uncovered = next !== 'stock' && a.dataset.app === gaps[next];
      return setStyle(a, uncovered ? 'stock' : next, i * 35);
    }));
    if (myRun !== runId) return;
    if (next !== 'stock') {
      const gapApp = apps.find((a) => a.dataset.app === gaps[next]);
      if (gapApp) markGap(gapApp);
    }
    report();
  };

  const fixGap = async () => {
    if (pack === 'stock' || gapFixed) return;
    const myRun = runId;
    const app = apps.find((a) => a.dataset.app === gaps[pack]);
    if (!app) return;
    clearGapA11y(app);
    gapFixed = true;
    fixBtn.hidden = true;
    await setStyle(app, pack, 0);
    if (myRun === runId) report();
  };

  buttons.forEach((b) => b.addEventListener('click', () => {
    if (b.dataset.pack === pack) return;
    choose(b.dataset.pack);
  }));
  fixBtn.addEventListener('click', fixGap);
  screen.addEventListener('click', (e) => {
    if (e.target.closest('.app.gap')) fixGap();
  });
  screen.addEventListener('keydown', (e) => {
    if ((e.key === 'Enter' || e.key === ' ') && e.target.closest('.app.gap')) {
      e.preventDefault();
      fixGap();
    }
  });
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
      });
    });
    pills.forEach((p) => p.addEventListener('click', () => setStep(Number(p.dataset.go))));
  }
}

/* Screenshots: foldable light/dark toggle */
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
      if (label) label.textContent = open ? 'Fold & go light' : 'Unfold & go dark';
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

    const captionFor = (img) => {
      const gCap = img.closest('.g-item')?.querySelector('figcaption')?.textContent?.trim();
      return gCap ? `${gCap} — ${img.alt}` : img.alt;
    };

    for (const img of zoomImgs) {
      const key = img.getAttribute('src');
      if (!indexBySrc.has(key)) {
        indexBySrc.set(key, items.length);
        items.push({ src: key, alt: img.alt, cap: captionFor(img) });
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
        } else if (host.classList.contains('compare-device')) {
          const range = $('#cmp-range');
          img = (range && Number(range.value) >= 50) ? $('.cmp-after', host) : $('.cmp-before', host);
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
