// 首屏的小钢琴：应用里“等待”方式的样子，按对了才到下一个音。不用任何外部库。
(() => {
  const root = document.querySelector("[data-piano]"); if (!root) return;
  const base = root.dataset.base, T = JSON.parse(root.querySelector("[data-text]").textContent);
  const staff = root.querySelector(".staff"), keys = root.querySelector(".keys"), say = root.querySelector(".coach p"), action = root.querySelector(".coach button");

  // 欢乐颂第一句：音、拍数、指法
  const tune = [[64,1,3],[64,1,3],[65,1,4],[67,1,5],[67,1,5],[65,1,4],[64,1,3],[62,1,2],[60,1,1],[60,1,1],[62,1,2],[64,1,3],[64,1.5,3],[62,.5,2],[62,2,2]];
  const names = ["C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B"], black = new Set([1,3,6,8,10]);
  const letters = { a:60, w:61, s:62, e:63, d:64, f:65, t:66, g:67, y:68, h:69, u:70, j:71, k:72 };
  const name = m => names[m % 12];
  let at = 0, listening = 0, timers = [];

  // ---- 声音：第一次按键时才下载五个采样，其余的音由它们变调 ----
  const samples = { C3:48, Fs3:54, C4:60, Fs4:66, C5:72 };
  let audio, buffers;
  function wake() {
    if (audio) { if (audio.state === "suspended") audio.resume(); return; }
    const Ctx = window.AudioContext || window.webkitAudioContext; if (!Ctx) return;
    audio = new Ctx();
    buffers = Promise.all(Object.entries(samples).map(async ([n, m]) => {
      const r = await fetch(`${base}sound/${n}.mp3`);
      return [m, await new Promise(async (ok, no) => audio.decodeAudioData(await r.arrayBuffer(), ok, no))];
    })).catch(() => []);
  }
  async function sound(midi) {
    wake(); if (!audio) return;
    const asked = performance.now(), list = await buffers;
    if (!list.length || performance.now() - asked > 600) return;      // 下载太慢时，迟到的声音不如没有
    const [m, buffer] = list.reduce((a, b) => Math.abs(b[0] - midi) < Math.abs(a[0] - midi) ? b : a);
    const s = audio.createBufferSource(), g = audio.createGain();
    s.buffer = buffer; s.playbackRate.value = 2 ** ((midi - m) / 12); g.gain.value = 2.4;
    s.connect(g).connect(audio.destination); s.start();
  }

  // ---- 键盘：按屏幕宽度决定画多少个键 ----
  const el = new Map();
  function build() {
    const w = innerWidth, [lo, hi] = w < 640 ? [60, 72] : w < 960 ? [55, 76] : [48, 76];
    if (keys.dataset.range === `${lo}-${hi}`) return;
    keys.dataset.range = `${lo}-${hi}`; keys.textContent = ""; el.clear();
    const whites = []; for (let m = lo; m <= hi; m++) if (!black.has(m % 12)) whites.push(m);
    keys.style.setProperty("--n", whites.length);
    const make = (m, c) => { const k = document.createElement("button"); k.type = "button"; k.tabIndex = -1; k.className = c; k.dataset.midi = m; k.setAttribute("aria-label", name(m) + (Math.floor(m / 12) - 1)); el.set(m, k); keys.append(k); return k; };
    whites.forEach(m => {
      const k = make(m, "w"), l = Object.keys(letters).find(x => letters[x] === m);
      k.innerHTML = `<b>${l ? `<kbd>${l.toUpperCase()}</kbd>` : ""}${name(m)}</b>`; if (l) k.classList.add("mapped");
    });
    for (let m = lo; m <= hi; m++) if (black.has(m % 12)) make(m, "b").style.left = `${whites.filter(x => x < m).length / whites.length * 100}%`;
  }

  // ---- 谱子：换成可以上色的 SVG；取不到时留着原来的图 ----
  let shown = "";
  async function engrave() {
    const v = innerWidth < 640 ? "narrow" : "wide"; if (v === shown) return; shown = v;
    try { const r = await fetch(`${base}img/staff-${v}.svg`); if (!r.ok) return; const t = await r.text(); if (v !== shown) return; staff.innerHTML = t; const s = staff.querySelector("svg"); s.setAttribute("role", "img"); s.setAttribute("aria-label", T.staff); paint(); } catch { /* 留着图 */ }
  }

  function paint() {
    for (let i = 0; i < tune.length; i++) { const n = staff.querySelector(`#n${i + 1}`); if (n) { n.classList.toggle("done", i < at); n.classList.toggle("now", i === at); } }
    el.forEach(k => { k.classList.remove("next"); k.querySelector("i")?.remove(); });
    const n = tune[at], k = n && el.get(n[0]);
    if (k) { k.classList.add("next"); const f = document.createElement("i"); f.textContent = n[2]; f.setAttribute("aria-hidden", "true"); k.append(f); }
    action.textContent = listening ? T.stop : at >= tune.length ? T.again : T.listen;
  }
  function tell(text, tone = "") { say.textContent = text; say.className = tone; }
  function flash(m, c, ms = 220) { const k = el.get(m); if (!k) return; k.classList.add(c); setTimeout(() => k.classList.remove(c), ms); }
  function halt() { timers.forEach(clearTimeout); timers = []; listening = 0; }

  function press(m) {
    if (listening) { halt(); at = 0; }
    sound(m); flash(m, "down", 160);
    if (at >= tune.length) return;
    const want = tune[at][0];
    if (m === want) {
      flash(m, "hit"); at++;
      if (at >= tune.length) tell(T.done, "good"); else tell(at === 1 ? T.first : T.next.replace("{n}", name(tune[at][0])).replace("{f}", tune[at][2]));
    } else { flash(m, "miss", 320); tell(T.wrong.replace("{a}", name(m)).replace("{b}", name(want)), "off"); }
    paint();
  }

  async function listen() {
    wake(); at = 0; listening = 1; tell(T.playing); paint();
    await buffers; if (!listening) return;
    let t = 150;
    tune.forEach(([m, beats], i) => { timers.push(setTimeout(() => { at = i; paint(); sound(m); flash(m, "down", beats * 480); }, t)); t += beats * 620; });
    timers.push(setTimeout(() => { halt(); at = 0; tell(T.turn); paint(); }, t + 300));
  }

  keys.addEventListener("pointerdown", e => { const k = e.target.closest("button"); if (k && e.button === 0) { e.preventDefault(); press(+k.dataset.midi); } });
  // 读屏软件只发 click，不发 pointerdown
  keys.addEventListener("click", e => { const k = e.target.closest("button"); if (k && e.detail === 0) press(+k.dataset.midi); });
  action.addEventListener("click", () => { if (listening) { halt(); at = 0; tell(T.start); paint(); } else if (at >= tune.length) { at = 0; tell(T.start); paint(); } else listen(); });
  addEventListener("keydown", e => {
    if (e.repeat || e.ctrlKey || e.metaKey || e.altKey || /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName)) return;
    const m = letters[e.key.toLowerCase()]; if (m === undefined || root.getBoundingClientRect().bottom < 80) return;
    press(m);
  });
  addEventListener("resize", () => { build(); engrave(); paint(); });

  action.hidden = false; build(); engrave(); tell(T.start); paint();
})();
