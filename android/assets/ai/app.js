/* 余白 AI 小组件 · DeepSeek-chan（大肥鱼） Live2D
 * 形象：原画/拆分 神宫凉子，Live2D 建模 霓虹猫_NeonNeko
 * 仅个人使用；模型文件不随 APK 对外分发。Cubism 5 SDK R5 / easy-live2d / PixiJS 8。
 */
(() => {
  'use strict';

  // Android WebView 的 fetch 不支持 file://（Chrome 桌面版支持），而 assets 里的模型/贴图
  // 全部是 file:// 加载。这里用 XHR 读本地文件，再包成标准 Response 给 easy-live2d。
  (function installFileFetch() {
    const nativeFetch = window.fetch;
    if (!nativeFetch) return;
    window.fetch = function (input, init) {
      const url = typeof input === 'string' ? input
        : (input && (input.url || input.href)) ? (input.url || input.href)
        : String(input || '');
      if (!/^file:/i.test(url)) return nativeFetch.call(this, input, init);
      return new Promise((resolve, reject) => {
        const xhr = new XMLHttpRequest();
        xhr.open('GET', url, true);
        xhr.responseType = 'arraybuffer';
        xhr.onload = () => {
          if (xhr.status === 0 || (xhr.status >= 200 && xhr.status < 300)) {
            const clean = url.split('?')[0].toLowerCase();
            const type = clean.endsWith('.json') ? 'application/json'
              : clean.endsWith('.png') ? 'image/png'
              : clean.endsWith('.jpg') || clean.endsWith('.jpeg') ? 'image/jpeg'
              : 'application/octet-stream';
            try {
              const headers = new Headers();
              headers.set('Content-Type', type);
              resolve(new Response(xhr.response, { status: 200, statusText: 'OK', headers }));
            } catch (e) { reject(e); }
          } else {
            reject(new Error('file fetch HTTP ' + xhr.status));
          }
        };
        xhr.onerror = () => reject(new Error('file fetch failed: ' + url));
        xhr.send();
      });
    };
  })();

  const PRIMARY = 'model/deepseek/deepseek.model3.json';
  const FALLBACK = 'model/c_0120.model3.json';
  const ELLEN = 'model/ellen/ellen.model3.json';
  const CHARACTERS = {
    dafeiyu: { path: PRIMARY, kind: 'deepseek', label: '大肥鱼' },
    ellen: { path: ELLEN, kind: 'ellen', label: '艾莲' }
  };
  const requestedCharacter = new URLSearchParams(location.search).get('character') || 'dafeiyu';
  const initialCharacter = CHARACTERS[requestedCharacter] ? requestedCharacter : 'dafeiyu';

  const stageEl = document.getElementById('stage');
  const bubble = document.getElementById('bubble');
  const bubbleText = document.getElementById('bubbleText');
  const hint = document.getElementById('hint');

  // 安卓里气泡由 Java 原生 TextView 绘制，WebView 内再画一层会重叠。
  const NATIVE_BUBBLE = !!(window.AndroidAI && typeof window.AndroidAI.onReady === 'function');

  // 日常轮换动作：不包含 detach 这种会拆件/换状态的动作。
  const MOTION_SAFE = ['wave', 'wave_back', 'grass_in', 'grass_out', 'finger_in', 'finger_out',
    'head_tilt', 'nod', 'sway', 'shy', 'excited'];
  // 待机小动作：只选不会改换装/道具状态的轻动作，避免站着站着把衣服或尾巴切掉。
  const IDLE_MICRO = [
    { id: 'm-head-smug', group: 'head_tilt', expr: 'smug', hold: 1900 },
    { id: 'm-nod-happy', group: 'nod', expr: 'happy', hold: 1700 },
    { id: 'm-sway-blush', group: 'sway', expr: 'blush', hold: 2200 },
    { id: 'm-shy-blush', group: 'shy', expr: 'blush', hold: 1900 },
    { id: 'm-head-blush', group: 'head_tilt', expr: 'blush', hold: 1700 },
    { id: 'm-nod-smug', group: 'nod', expr: 'smug', hold: 1600 }
  ];
  // 隔一段时间来一次明显一点的动作，但不含脱衣/换装/道具开关。
  const IDLE_BIG = [
    { id: 'b-wave', group: 'wave', expr: 'happy', hold: 2200 },
    { id: 'b-wave-back', group: 'wave_back', expr: 'smug', hold: 2100 },
    { id: 'b-excited', group: 'excited', expr: 'heart_eyes', hold: 2100 },
    { id: 'b-head-monocle', group: 'head_tilt', expr: 'monocle', hold: 2000 },
    { id: 'b-sway-happy', group: 'sway', expr: 'happy', hold: 2200 },
    { id: 'b-shy-heart', group: 'shy', expr: 'heart_eyes', hold: 2000 }
  ];
  // 点角色的即时反应：优先用明显、短、不会留下状态的动作。
  const TAP_LIBRARY = [
    { group: 'wave', expr: 'happy', hold: 2200 },
    { group: 'excited', expr: 'heart_eyes', hold: 2100 },
    { group: 'head_tilt', expr: 'smug', hold: 2100 },
    { group: 'shy', expr: 'blush', hold: 2200 },
    { group: 'nod', expr: 'happy', hold: 1800 },
    { group: 'sway', expr: 'blush', hold: 2200 },
    { group: 'wave_back', expr: 'smug', hold: 2100 }
  ];
  const MOTION_MS = {
    wave: 1250, wave_back: 1150, finger_in: 1400, finger_out: 1350,
    grass_in: 1350, grass_out: 1250, detach: 13200,
    head_tilt: 1750, nod: 1550, sway: 2500, shy: 1900, excited: 1650
  };

  // ==== 情感驱动表情（借 SoulLink_Live2D 的思路，本地实现）====
  // LLM 在回复最前面带一个 [标签]，Java 剥掉后把标签传进来，这里做映射。
  // 比原来的关键词正则可靠：正则遇到「我不难过了」会误判成 tears，语义标签不会。
  //
  // 只收「情绪」标签，不收状态开关。模型有 23 个表情，其中 skirt_toggle /
  // shoes_off / bunny / tail_toggle / chest / finger_on / finger_off 是换装与
  // 道具开关，一旦被 LLM 触发就会掀裙子、脱鞋、换装，必须挡在外面。
  const SAFE_EXPR = new Set([
    'happy', 'blush', 'smug', 'tears', 'heart_eyes', 'monocle',
    'loading', 'dizzy', 'sweat', 'black_face', 'lean', 'body_default'
  ]);
  const EMOTION_MAP = {
    happy:     { expr: 'happy',      motion: 'nod',       hold: 4200 },
    shy:       { expr: 'blush',      motion: 'shy',       hold: 4600 },
    smug:      { expr: 'smug',       motion: 'head_tilt', hold: 4200 },
    sad:       { expr: 'tears',      motion: 'sway',      hold: 5200 },
    angry:     { expr: 'black_face', motion: 'sway',      hold: 4200 },
    surprised: { expr: 'monocle',    motion: 'excited',   hold: 3600 },
    thinking:  { expr: 'loading',    motion: 'head_tilt', hold: 5200 },
    love:      { expr: 'heart_eyes', motion: 'wave_back', hold: 4400 },
    tired:     { expr: 'sweat',      motion: 'sway',      hold: 4600 },
    calm:      { expr: 'lean',       motion: 'nod',       hold: 4200 }
  };
  const EMOTION_ALIAS = {
    joy: 'happy', glad: 'happy', excited: 'happy', cheerful: 'happy',
    embarrassed: 'shy', bashful: 'shy', blush: 'shy',
    proud: 'smug', playful: 'smug', smirk: 'smug',
    sorrow: 'sad', blue: 'sad', upset: 'sad', cry: 'sad',
    mad: 'angry', annoyed: 'angry', angry: 'angry',
    shock: 'surprised', surprise: 'surprised', curious: 'surprised',
    think: 'thinking', pensive: 'thinking', confused: 'thinking',
    affection: 'love', lovey: 'love',
    sleepy: 'tired', exhausted: 'tired', bored: 'tired',
    neutral: 'calm', quiet: 'calm', gentle: 'calm'
  };

  // 情感"微表情"层：在预设表情之上再叠一层参数级的眉眼嘴角微调。
  // 思路取自 SoulLink_Live2D（MIT）：光切预设表情只是一张脸换另一张，
  // 真正像"有情绪"靠的是眉毛、眼球、嘴形的细小变化。
  //
  // 刻意不碰的参数：
  //   ParamEyeLOpen / ParamEyeROpen —— 眨眼系统在驱动，覆盖掉就不眨眼了
  //   ParamMouthOpenY              —— TTS 口型在用
  //   ParamAngleX/Y、BodyAngle*    —— 待机呼吸摆动在用
  // 只动眉毛、眼球、嘴形、轻微歪头（ParamAngleZ 待机摆动幅度很小，可接管）。
  const EMOTION_POSE = {
    happy:     { ParamBrowLY: 0.35, ParamBrowRY: 0.35, ParamBrowLAngle: 0.2, ParamBrowRAngle: 0.2,
                 ParamMouthForm: 0.85, EyeSmile: 0.55, ParamAngleZ: -2.0 },
    shy:       { ParamBrowLY: 0.45, ParamBrowRY: 0.45, ParamBrowLAngle: -0.3, ParamBrowRAngle: -0.3,
                 ParamMouthForm: 0.3, EyeSmile: 0.3, ParamEyeBallX: -0.35, ParamEyeBallY: -0.25,
                 ParamAngleZ: 5.0 },
    smug:      { ParamBrowLY: 0.3, ParamBrowRY: -0.1, ParamBrowLAngle: 0.35, ParamMouthForm: 0.6,
                 ParamEyeBallX: 0.25, ParamEyeBallY: -0.1, ParamAngleZ: -4.0 },
    sad:       { ParamBrowLY: 0.55, ParamBrowRY: 0.55, ParamBrowLAngle: -0.55, ParamBrowRAngle: -0.55,
                 ParamMouthForm: -0.75, ParamEyeBallY: -0.35, ParamAngleZ: 2.0 },
    angry:     { ParamBrowLY: -0.6, ParamBrowRY: -0.6, ParamBrowLAngle: 0.7, ParamBrowRAngle: 0.7,
                 ParamMouthForm: -0.5, ParamAngleZ: -3.0 },
    surprised: { ParamBrowLY: 0.8, ParamBrowRY: 0.8, ParamMouthForm: 0.1, ParamEyeBallY: 0.15 },
    thinking:  { ParamBrowLY: 0.25, ParamBrowRY: -0.05, ParamBrowLAngle: 0.5,
                 ParamMouthForm: -0.15, ParamEyeBallX: 0.45, ParamEyeBallY: 0.4, ParamAngleZ: 4.0 },
    love:      { ParamBrowLY: 0.4, ParamBrowRY: 0.4, ParamMouthForm: 0.9, EyeSmile: 0.7,
                 ParamAngleZ: -3.0 },
    tired:     { ParamBrowLY: 0.15, ParamBrowRY: 0.15, ParamBrowLAngle: -0.35, ParamBrowRAngle: -0.35,
                 ParamMouthForm: -0.3, ParamEyeBallY: -0.3, ParamAngleZ: 3.0 },
    calm:      { ParamBrowLY: 0.1, ParamBrowRY: 0.1, ParamMouthForm: 0.25, EyeSmile: 0.2 }
  };
  let poseValues = null;
  let poseUntil = 0;

  // 这套模型的 23 个「表情」其实全是 key 开关（exp3.json 里就一条 key4=1 Add），
  // 实测 expressionCtrl.setExpression(name) 在模拟器上不产生任何画面变化，
  // 但直接写 key 参数可以（和我们的微表情走同一条通道，已验证有效）。
  // 所以这里按 key 直接驱动，expression 调用保留给别的模型兜底。
  const EXPR_KEY = {
    black_face: 'key1', tears: 'key2', dizzy: 'key3', heart_eyes: 'key4',
    happy: 'key5', smug: 'key6', blush: 'key7', loading: 'key8',
    glasses: 'key11', monocle: 'key12', sweat: 'key13'
  };
  const ALL_KEYS = ['key1', 'key2', 'key3', 'key4', 'key5', 'key6', 'key7',
                    'key8', 'key11', 'key12', 'key13'];
  let activeKey = null;      // 当前该置 1 的 key
  let keysDirty = false;     // 需要把整组 key 重新落一次

  // ==== 闲置道具彩蛋 ====
  // 这些 Clothes*/Movement*/key9/key10 都在 LLM 白名单之外——不能让 AI 聊天到一半
  // 自己掀裙子或脱鞋。但闲置时自己玩一下是可控的，前提是**一定会还原**：
  // 记下原值 → 打开 → 停几秒 → 改回原值，不会让角色一直挂着某个状态。
  const PROP_GAGS = [
    { id: 'grass',  params: { Movement1: 1 },  hold: 4600 },   // 叼狗尾草
    { id: 'finger', params: { Movement3: 1 },  hold: 3200 },   // 竖食指
    { id: 'basin',  params: { key10: 1 },      hold: 3800 },   // 头顶大钢盆
    { id: 'teeth',  params: { key9: 1 },       hold: 3000 },   // 露大牙
    { id: 'tail',   params: { Clothes5: -1 },  hold: 3800 },   // 尾巴
    { id: 'shoes',  params: { Clothes4: 1 },   hold: 3800 },   // 鞋子
    { id: 'skirt',  params: { Clothes1: -1 },  hold: 3800 },   // 长短裙
    { id: 'chest',  params: { Clothes3: 1 },   hold: 3600 }    // 胸口衣服
  ];
  let gagSaved = null;   // { 参数ID: 打开前的值 }
  let gagTimer = 0;

  function readParam(id) {
    try {
      // sprite._model 是包装层（带 expressionCtrl/motionCtrl），
      // 真正能取当前值的是它内部的 CubismModel，所以往下探一层。
      const w = model && model._model;
      if (!w) return null;
      if (typeof w.getParameterValueById === 'function') return w.getParameterValueById(id);
      if (w._model && typeof w._model.getParameterValueById === 'function') {
        return w._model.getParameterValueById(id);
      }
    } catch (e) { }
    return null;
  }

  /** 还原上一个彩蛋。重复调用安全，随时可以打断。 */
  function restoreGag() {
    clearTimeout(gagTimer);
    gagTimer = 0;
    if (!gagSaved) return;
    for (const k in gagSaved) setParam(k, gagSaved[k] == null ? 0 : gagSaved[k]);
    gagSaved = null;
    console.log('gag restore');
  }

  /** 播一次道具彩蛋；条件不合适（在说话/正在做动作）就返回 false 让调用方回退。 */
  function runGag(g) {
    if (!model || destroyed || !motionEnabled) return false;
    // 说话中说「脱鞋」会打断配音的口型，彩蛋只在真正安静时出现
    if (talkUntil) return false;
    if (performance.now() < actionUntil) return false;
    restoreGag();
    const saved = {};
    for (const k in g.params) saved[k] = readParam(k);
    gagSaved = saved;
    for (const k in g.params) setParam(k, g.params[k]);
    console.log('gag on: ' + g.id);
    actionUntil = Math.max(actionUntil, performance.now() + g.hold + 400);
    actionUntil = Math.max(actionUntil, performance.now() + g.hold + 400);
    markActive(g.hold + 1600);
    clearTimeout(gagTimer);
    gagTimer = setTimeout(() => { if (!destroyed) restoreGag(); }, g.hold);
    return true;
  }

  function clearPose() {
    poseValues = null;
    poseUntil = 0;
    if (activeKey) { activeKey = null; keysDirty = true; }
  }

  /** 把一个情感标签落到表情 + 动作 + 微表情上；不认识就返回 false 交给关键词兜底。 */
  function applyEmotion(tag, holdScale) {
    if (!model || !tag) return false;
    let key = String(tag).trim().toLowerCase();
    key = EMOTION_ALIAS[key] || key;
    const m = EMOTION_MAP[key];
    if (!m) { clearPose(); return false; }
    restoreGag();   // 来消息/要说话了，先把手上的道具收掉再上表情
    const hold = m.hold * (holdScale == null ? 1 : holdScale);
    // 预设表情负责大形（脸红/爱心眼/流泪这些美术做好的），参数层负责眉眼嘴角细节。
    if (m.expr && SAFE_EXPR.has(m.expr)) setExpression(m.expr, hold);
    if (m.motion && motionEnabled) playMotion(m.motion, 0, lib ? lib.Priority.Normal : 2);
    poseValues = EMOTION_POSE[key] || null;
    poseUntil = poseValues ? performance.now() + hold : 0;
    // key 开关：同一时刻只允许一个（happy/smug/dizzy 都会互相清零）。
    const k = m.expr ? EXPR_KEY[m.expr] : null;
    activeKey = k || null;
    keysDirty = true;
    return true;
  }

  let app = null;
  // 闲置时 12fps：呼吸/眨眼是慢动作，肉眼几乎看不出差别；
  // 触摸、动作、说话时临时提到 30fps，保证交互手感。系统省电再降到 8fps。
  const IDLE_FPS = 12;
  const ACTIVE_FPS = 30;
  const SAVE_FPS = 8;
  let fpsActiveUntil = 0;
  let fpsPowerSave = false;
  let fpsTimer = 0;

  function applyFps() {
    if (!app || !app.ticker) return;
    const target = fpsPowerSave ? SAVE_FPS
      : (performance.now() < fpsActiveUntil ? ACTIVE_FPS : IDLE_FPS);
    try {
      if (app.ticker.maxFPS !== target) app.ticker.maxFPS = target;
    } catch (e) { }
  }

  function markActive(ms) {
    fpsActiveUntil = performance.now() + (ms || 4000);
    applyFps();
    clearTimeout(fpsTimer);
    fpsTimer = setTimeout(applyFps, (ms || 4000) + 80);
  }

  function applyPowerSave(on) {
    fpsPowerSave = !!on;
    applyFps();
  }
  window.setYohakuPowerSave = applyPowerSave;

  // WebView 被 onPause 或切后台时，rAF 可能被系统节流但不保证彻底停；
  // 页面自己再停一次 ticker，回到前台时恢复。
  document.addEventListener('visibilitychange', () => {
    if (!app || !app.ticker) return;
    try {
      if (document.hidden) app.ticker.stop();
      else { app.ticker.start(); applyFps(); }
    } catch (e) { }
  });

  let model = null;
  let lib = null;
  let talkUntil = 0;
  let mouthTarget = 0;
  let mouthShown = 0;
  let mouthAt = 0;
  let hintTimer = 0;
  let bubbleTimer = 0;
  let expressionTimer = 0;
  let idleBeatTimer = 0;
  let idleBigTimer = 0;
  let modelKind = CHARACTERS[initialCharacter].kind;
  let destroyed = false;
  let motionEnabled = true;
  let expressionNames = new Set();
  let actionCursor = 0;
  let interactionCursor = 0;
  let actionUntil = 0;
  let gestureUntil = 0;
  let lastInteractionCall = 0;
  let lastIdleId = '';

  const pick = (arr) => arr[Math.floor(Math.random() * arr.length)];

  function callAndroid(name, ...args) {
    try {
      if (window.AndroidAI && typeof window.AndroidAI[name] === 'function') {
        window.AndroidAI[name](...args);
      }
    } catch (e) { /* 独立 HTML 预览时没有桥接 */ }
  }

  function hideHintSoon(ms) {
    clearTimeout(hintTimer);
    hintTimer = setTimeout(() => hint.classList.add('hide'), ms || 3800);
  }

  function showHint(text, stay) {
    hint.textContent = text || '点我互动 · 长按对话';
    hint.classList.remove('hide');
    if (!stay) hideHintSoon(4600);
  }

  function hideBubbleLater(ms) {
    clearTimeout(bubbleTimer);
    bubbleTimer = setTimeout(() => bubble.classList.remove('show'), ms || 15000);
  }

  function setBubble(text, cls) {
    if (NATIVE_BUBBLE) return;
    bubble.classList.remove('error');
    if (cls) bubble.classList.add(cls);
    bubbleText.textContent = text;
    bubble.classList.add('show');
    hint.classList.add('hide');
  }

  function talk(ms) {
    talkUntil = performance.now() + ms;
    markActive(ms + 900);
  }

  function setParam(id, value) {
    if (!model) return;
    try { model.setParameterValueById(id, value); } catch (e) { }
  }

  // easy-live2d 的外层 sprite 包了 expressionCtrl / motionCtrl，真正的 CubismModel 在里面。
  function coreCubismModel() {
    const w = model && model._model;
    if (!w) return null;
    if (typeof w.getModel === 'function') return w.getModel();
    return w._model || w;
  }

  // 调试用：只读句柄，方便 WebView DevTools 里核对 drawable / part。
  window.__yohakuDebug = {
    model: () => model,
    cm: () => coreCubismModel(),
    info: () => {
      const cm = coreCubismModel();
      const s = model;
      const w = s && s._model;
      return {
        kind: typeof modelKind !== 'undefined' ? modelKind : '?',
        spriteKeys: s ? Object.keys(s).slice(0, 40) : [],
        wrapperKeys: w ? Object.keys(w).slice(0, 40) : [],
        cmKeys: cm ? Object.keys(cm).slice(0, 40) : [],
        parts: cm && cm.getPartCount ? cm.getPartCount() : -1,
        drawables: cm && cm.getDrawableCount ? cm.getDrawableCount() : -1
      };
    }
  };

  // 艾莲模型的作者水印不是单一部件：Part17「水印组合」只是其中一组，
  // 两行字实际挂在「撑脸手」「裙子后」这类伪装部件下（名字会骗人）。
  // Part51/85 里混有身体的 clipping mask：94/183 绝不能碰；
  // 这里用实测过的白名单，只动文字候选件，避免碰 mask 和脸部皮肤。
  const ELLEN_CREDIT_PART_IDS = ['Part51', 'Part85'];
  // 95 号是脸部/身体共用层：压 0 会把脸的分层打穿，露出矩形基底。
  // 先排除它，保住脸；剩余极淡的署名不再动。
  const ELLEN_CREDIT_HIDE_IDS = [91, 92, 93, 355, 476, 178, 179, 180, 229];
  function ellenWatermarkParts() {
    const cm = coreCubismModel();
    if (!cm || typeof cm.getPartCount !== 'function'
        || typeof cm.getPartId !== 'function'
        || typeof cm.setPartOpacityByIndex !== 'function') return [];
    const n = cm.getPartCount();
    let root = -1;
    const partIds = [];
    for (let i = 0; i < n; i++) {
      let id = '';
      try {
        const raw = cm.getPartId(i);
        id = raw && typeof raw.getString === 'function' ? raw.getString() : String(raw || '');
      } catch (e) { partIds[i] = ''; continue; }
      partIds[i] = id;
      if (root < 0 && (id === 'Part17' || id.indexOf('水印') >= 0)) root = i;
    }
    if (root < 0) { console.warn('watermark part not found'); return []; }
    // 只把 Part17 自身的 part opacity 压 0；绝不能沿部件父子树向下蔓延。
    // Part17 是顶层的分组部件，脸/眼/嘴等大量部件都挂在它下面，向下压 0
    // 会把整张脸的分层一起隐藏，只剩一张方形脸基底，形成“图层放错”的矩形块。
    const out = new Set([root]);
    const extraParts = new Set();
    for (let i = 0; i < n; i++) {
      if (ELLEN_CREDIT_PART_IDS.indexOf(partIds[i]) >= 0) extraParts.add(i);
    }
    const arr = Array.from(out);
    for (const i of arr) cm.setPartOpacityByIndex(i, 0);
    let drawables = 0;
    const drawableList = [];
    try {
      if (typeof cm.getDrawableCount === 'function'
          && typeof cm.getDrawableParentPartIndex === 'function') {
        const hidden = new Set(arr);
        for (let i = 0; i < cm.getDrawableCount(); i++) {
          const par = cm.getDrawableParentPartIndex(i);
          let id = '';
          try {
            const raw = cm.getDrawableId(i);
            id = raw && typeof raw.getString === 'function' ? raw.getString() : String(raw || '');
          } catch (e) { }
          // Part17 里除了 WaterMark*，还混了 ArtMesh 身体件；只动水印字。
          // 伪装部件只压实测白名单，不碰 94/183 等 clipping mask。
          const isWaterMark = hidden.has(par) && id.indexOf('WaterMark') === 0;
          const isCredit = extraParts.has(par) && ELLEN_CREDIT_HIDE_IDS.indexOf(i) >= 0;
          if (isWaterMark || isCredit) {
            drawables++;
            drawableList.push(i);
          }
        }
      }
    } catch (e) { }
    watermarkDrawableIndices = drawableList;
    watermarkDrawableSet = new Set(drawableList);
    installWatermarkOpacityGuard(cm);
    let names = [];
    try {
      for (const i of drawableList) {
        let id = '';
        const raw = cm.getDrawableId(i);
        id = raw && typeof raw.getString === 'function' ? raw.getString() : String(raw || '');
        let tex = -1;
        try { tex = cm.getDrawableTextureIndex(i); } catch (e) { }
        names.push(id + '@' + tex);
      }
    } catch (e) { }
    console.log('watermark tree hidden: ' + arr.length + ' parts, ' + drawables + ' drawables from #' + root
        + ' [' + names.join('|') + ']');
    return arr;
  }
  let watermarkPartIndices = [];
  let watermarkDrawableIndices = [];
  let watermarkDrawableSet = new Set();
  let watermarkOpacityArray = null;
  let watermarkOpacityGuardInstalled = false;
  // 设备上的 Cubism 更新会在每帧把 opacities 从模型里重新写回来，单次赋值会被覆盖。
  // 注意：不能用 Proxy 包 opacities——实测会让 Cubism 的 clipping mask 失效，
  // 脸部只剩一块矩形基底。这里换成普通 Float32Array，并在 update 后重新压 0。
  function installWatermarkOpacityGuard(cm) {
    if (watermarkOpacityGuardInstalled || !cm || !cm._model || !cm._model.drawables) return;
    const d = cm._model.drawables;
    const base = d.opacities;
    if (!base) return;
    try {
      const arr = new Float32Array(base.length);
      for (let i = 0; i < base.length; i++) arr[i] = base[i];
      d.opacities = arr;
      watermarkOpacityArray = arr;
      if (typeof cm.update === 'function' && !cm.__yohakuUpdateWrapped) {
        const orig = cm.update.bind(cm);
        cm.update = function (...args) {
          const r = orig(...args);
          applyWatermarkOpacity();
          return r;
        };
        cm.__yohakuUpdateWrapped = true;
      }
      watermarkOpacityGuardInstalled = true;
      console.log('watermark opacity guard installed (array, no proxy)');
    } catch (e) { console.warn('watermark opacity guard failed', e); }
  }
  function applyWatermarkOpacity() {
    const cm = coreCubismModel();
    if (!cm || !cm._model || !cm._model.drawables || !watermarkOpacityArray) return;
    const d = cm._model.drawables;
    if (d.opacities !== watermarkOpacityArray) d.opacities = watermarkOpacityArray;
    for (const i of watermarkDrawableIndices) {
      try { watermarkOpacityArray[i] = 0; } catch (e) { }
    }
  }
  function pinEllenWatermark() {
    if (modelKind !== 'ellen' || !watermarkPartIndices.length) return;
    try {
      const cm = coreCubismModel();
      if (cm && typeof cm.setPartOpacityByIndex === 'function') {
        for (const i of watermarkPartIndices) cm.setPartOpacityByIndex(i, 0);
      }
      applyWatermarkOpacity();
    } catch (e) { }
  }

  // Java 配音开始/结束时调用：口型跟着真实声音，而不是先按字数猜。
  window.startTalk = function () {
    talkUntil = Number.MAX_SAFE_INTEGER;
    mouthTarget = 0;
    mouthShown = 0;
    mouthAt = 0;
    markActive(60000);
  };

  // Java 每 30~40ms 送一次当前播放音频的响度；口型只跟这个值走。
  // 拿不到响度（例如系统 TTS）时，ticker 会退化到轻量正弦，避免一直闭嘴。
  window.setMouth = function (v) {
    const n = Number(v);
    if (!isFinite(n)) return;
    mouthTarget = Math.max(0, Math.min(1, n));
    mouthAt = performance.now();
    markActive(2600);
  };

  window.stopTalk = function () {
    talkUntil = 0;
    mouthTarget = 0;
    mouthShown = 0;
    mouthAt = 0;
    markActive(1400);
    if (!model) return;
    try { model.setParameterValueById('ParamMouthOpenY', 0); } catch (e) { }
  };

  window.showThinking = function (text) {
    markActive(5000);
    if (!NATIVE_BUBBLE) {
      setBubble(text || '让我想想', '');
      bubble.classList.add('thinking');
      bubbleText.innerHTML = '<span class="dots">' + (text || '让我想想') + '</span>';
    }
    hideBubbleLater(60000);
  };

  window.showReply = function (text, emotion) {
    const s = String(text || '').trim();
    if (!NATIVE_BUBBLE) setBubble(s || '……', '');
    talk(Math.min(5200, 900 + s.length * 95));
    // 优先用 LLM 给的情感标签；没有标签（老用户自定义了 prompt）再退回关键词判断。
    if (!applyEmotion(emotion)) reactToReply(s);
    hideBubbleLater(18000);
  };

  window.showError = function (text) {
    if (!NATIVE_BUBBLE) setBubble(String(text || '接口没有回应'), 'error');
    hideBubbleLater(12000);
  };

  window.showHint = showHint;
  window.hideBubble = function () { bubble.classList.remove('show'); };

  // 手势/Java 菜单可用：按名字切表情；不存在的名字会被忽略。
  window.setExpression = function (name, holdMs) {
    markActive((holdMs === undefined ? 5000 : Number(holdMs) || 0) + 800);
    setExpression(String(name || ''), holdMs === undefined ? 5000 : Number(holdMs) || 0);
  };

  // Java / 控制台可用：手动播指定彩蛋；传 'restore' 立刻还原。
  window.playGag = function (id) {
    if (id === 'restore') { restoreGag(); return true; }
    const g = id ? PROP_GAGS.filter((x) => x.id === id)[0] : null;
    return runGag(g || pick(PROP_GAGS));
  };
  window.getGags = function () { return PROP_GAGS.map((g) => g.id); };

  // 手势/Java 菜单可用：播放指定动作组。
  window.playMotion = function (group, no, priority) {
    markActive(5000);
    playMotion(String(group || ''), Number(no) || 0, priority === undefined ? null : Number(priority));
  };

  // Java / 控制台可用：按情感标签切表情+动作；白名单外的一律忽略。
  window.playEmotion = function (tag) {
    if (applyEmotion(tag)) markActive(6000);
  };

  const ACTION_LIBRARY = [
    { group: 'wave', expr: 'happy', hold: 3600 },
    { group: 'wave_back', expr: 'smug', hold: 3600 },
    { group: 'finger_in', expr: 'finger_on', out: 'finger_out', outExpr: 'finger_off', hold: 3200 },
    { group: 'grass_in', expr: 'happy', out: 'grass_out', hold: 3200 },
    { group: 'detach', expr: 'black_face', hold: 4200 },
    { group: 'head_tilt', expr: 'smug', hold: 3000 },
    { group: 'nod', expr: 'happy', hold: 2800 },
    { group: 'sway', expr: 'blush', hold: 3400 },
    { group: 'shy', expr: 'blush', hold: 3200 },
    { group: 'excited', expr: 'heart_eyes', hold: 3000 }
  ];
  function runAction(a, priority) {
    if (!a || destroyed) return;
    clearPose();   // 新手势动作要覆盖掉上一轮的情绪微表情，避免两套表情打架
    restoreGag();  // 有人点它/来消息了，先把手上的道具收掉
    const now = performance.now();
    const p = priority == null ? (lib ? lib.Priority.Normal : 2) : priority;
    const motionMs = MOTION_MS[a.group] || 2000;
    gestureUntil = Math.max(gestureUntil, now + motionMs + 250);
    if (a.out) {
      actionUntil = Math.max(actionUntil,
        now + a.hold + (MOTION_MS[a.out] || 1500) + 400);
    } else {
      actionUntil = Math.max(actionUntil, now + motionMs + 700);
    }
    setExpression(a.expr, a.hold);
    playMotion(a.group, 0, p);
    if (a.out) {
      setTimeout(() => {
        if (destroyed) return;
        playMotion(a.out, 0, p);
        if (a.outExpr) setExpression(a.outExpr, 1200);
      }, a.hold);
    }
  }

  // 长按菜单里的“逗她一下”：轮换动作/表情，尽量把模型的全部动作与 23 个表情都用起来。
  window.playRandomAction = function () {
    if (!model) return;
    markActive(6000);
    runAction(ACTION_LIBRARY[actionCursor++ % ACTION_LIBRARY.length]);
  };

  // 点角色：立刻做一个明显的小反应，不弹任何对话框。
  // pointerup 直接播，避免等 Java 桥往返；260ms 去重只防合成触摸重复触发。
  window.playInteraction = function () {
    if (!model) return;
    markActive(5000);
    const now = performance.now();
    if (now - lastInteractionCall < 260) return;
    lastInteractionCall = now;
    const a = TAP_LIBRARY[interactionCursor++ % TAP_LIBRARY.length];
    runAction(a, lib ? lib.Priority.Force : 3);
  };

  function pickIdle(pool) {
    if (!pool || !pool.length) return null;
    let a = pick(pool);
    for (let i = 0; i < 3 && pool.length > 1 && a.id === lastIdleId; i++) a = pick(pool);
    lastIdleId = a.id || a.group;
    return a;
  }

  function idleNow(pool) {
    if (!model || destroyed || !motionEnabled) return false;
    if (talkUntil) return false;
    if (performance.now() < actionUntil) return false;
    const a = pickIdle(pool);
    runAction(a);
    return true;
  }

  function scheduleIdleBeat(delay) {
    clearTimeout(idleBeatTimer);
    const wait = delay || (4200 + Math.random() * 3200);
    idleBeatTimer = setTimeout(() => {
      if (destroyed) return;
      if (Math.random() < 0.88) idleNow(IDLE_MICRO);
      scheduleIdleBeat(4200 + Math.random() * 3200);
    }, Math.max(700, wait));
  }

  function scheduleIdleBig(delay) {
    clearTimeout(idleBigTimer);
    const wait = delay || (17000 + Math.random() * 10000);
    idleBigTimer = setTimeout(() => {
      if (destroyed) return;
      // 大约四成的「大动作」换成道具彩蛋，让闲置时偶尔有点小惊喜；
      // 彩蛋条件不满足（在说话/正在动作）就退回普通大动作。
      let ok = false;
      if (Math.random() < 0.45) ok = runGag(pick(PROP_GAGS));
      if (!ok) ok = idleNow(IDLE_BIG);
      scheduleIdleBig(ok ? (18000 + Math.random() * 10000) : (3500 + Math.random() * 2500));
    }, Math.max(1000, wait));
  }

  window.getLive2DCapabilities = function () {
    return {
      expressions: Array.from(expressionNames),
      motions: model && typeof model.getMotions === 'function'
        ? model.getMotions().map((m) => m.group + '#' + m.no)
        : [],
      mouth: 'ParamMouthOpenY'
    };
  };

  async function init() {
    lib = window.YohakuLive2D;
    if (!lib) {
      fail('Cubism 5 运行时没有加载');
      return;
    }

    const canvas = document.createElement('canvas');
    canvas.id = 'live2d';
    stageEl.appendChild(canvas);

    app = new lib.Application();
    try {
      await app.init({
        canvas,
        width: Math.max(1, stageEl.clientWidth),
        height: Math.max(1, stageEl.clientHeight),
        backgroundAlpha: 0,
        antialias: true,
        autoDensity: true,
        // 磁贴只有几百 px 宽；DPR 3 会把后台缓冲放大到约 9 倍面积。
        // 2.0 在高密度平板上仍清晰，GPU 填充率直接少一半以上。
        resolution: Math.min(window.devicePixelRatio || 1, 2),
        preference: 'webgl'
      });
    } catch (e) {
      fail('WebGL 初始化失败：' + errText(e));
      return;
    }

    applyFps();
    markActive(6000);

    lib.Config.MotionGroupIdle = 'idle';

    const prefer = CHARACTERS[initialCharacter];
    try {
      model = await loadModel(prefer.path);
      modelKind = prefer.kind;
      console.log('character=' + initialCharacter + ' path=' + prefer.path);
    } catch (e) {
      console.warn('character model failed, fallback to dafeiyu', e);
      try {
        model = await loadModel(PRIMARY);
        modelKind = 'deepseek';
      } catch (e2) {
        try {
          model = await loadModel(FALLBACK);
          modelKind = 'legacy';
        } catch (e3) {
          fail('模型加载失败：' + errText(e3));
          return;
        }
      }
    }

    if (destroyed) return;

    try {
      const list = model.getExpressions ? model.getExpressions() : [];
      expressionNames = new Set(list.map((it) => String(it && (it.name || it.expressionId) || it)));
    } catch (e) { expressionNames = new Set(); }
    // 换模型时最常踩的坑：表达式名对不上，setExpression 静默跳过、看着像"没反应"。
    // 这行日志是排查这类问题的唯一线索，别删。
    console.log('expressions=' + expressionNames.size
        + (expressionNames.size ? ' [' + Array.from(expressionNames).join(',') + ']' : ' (空!)'));

    if (modelKind === 'ellen') {
      watermarkPartIndices = ellenWatermarkParts();
      // 菜单/切后台会暂停 ticker，idle 的 PartOpacity 可能把水印拉回来；低频兜底再压一次。
      setInterval(pinEllenWatermark, 80);
      document.addEventListener('visibilitychange', () => {
        if (!document.hidden) pinEllenWatermark();
      });
    }

    fit();
    window.addEventListener('resize', fit);

    motionEnabled = new URLSearchParams(location.search).get('nomotion') !== '1';
    if (motionEnabled) {
      try {
        await model.startMotion({ group: 'idle', no: 0, priority: lib.Priority.Idle });
      } catch (e) { console.warn('idle motion', e); }
    }

    app.ticker.add(() => {
      if (!model) return;
      // idle 动作里有 PartOpacity 曲线，会把水印部件的透明度拉回来；每帧压住。
      // 用 LOW 优先级，尽量排在模型 update 之后执行。
      if (modelKind === 'ellen' && watermarkPartIndices.length) pinEllenWatermark();
      const now = performance.now();
      if (talkUntil && now < talkUntil) {
        // 有真实响度就跟着响度；连续 360ms 没有新值才退回正弦（系统 TTS 兜底）。
        const hasLevel = mouthAt && now - mouthAt < 360;
        const target = hasLevel
          ? mouthTarget
          : (Math.sin(now / 85) + 1) * 0.16;
        // 张得快、合得慢：音节起音更跟手，句尾也不会突然啪一下闭上。
        const k = target > mouthShown ? 0.72 : 0.34;
        mouthShown += (target - mouthShown) * k;
        try { model.setParameterValueById('ParamMouthOpenY', mouthShown); } catch (e) { }
      } else if (talkUntil) {
        talkUntil = 0;
        mouthTarget = 0;
        mouthShown = 0;
        mouthAt = 0;
        try { model.setParameterValueById('ParamMouthOpenY', 0); } catch (e) { }
      }
      if (!motionEnabled) return;

      // 模型自带的 idle 只动特效参数，头/身体基本是静止的。
      // 这里补一层很轻的呼吸和重心摆动，让两次小动作之间也不是一张静止画。
      if (now >= gestureUntil) {
        const t = now / 1000;
        setParam('ParamAngleX', Math.sin(t * 0.58) * 1.7 + Math.sin(t * 0.23 + 0.8) * 0.45);
        setParam('ParamAngleY', Math.sin(t * 0.44 + 1.2) * 1.05);
        setParam('ParamAngleZ', Math.sin(t * 0.39 + 0.5) * 1.05);
        setParam('ParamBodyAngleX', Math.sin(t * 0.31 + 2.0) * 0.85);
        setParam('ParamBodyAngleY', Math.sin(t * 0.27 + 0.9) * 0.45);
        setParam('ParamBodyAngleZ', Math.sin(t * 0.35 + 2.3) * 0.65);
        setParam('ParamEyeBallX', Math.sin(t * 0.26 + 0.4) * 0.28);
        setParam('ParamEyeBallY', Math.sin(t * 0.19 + 1.4) * 0.12);
      }
      // 情感微表情：叠在预设表情和待机摆动之上，覆盖眉毛/眼球/嘴形/歪头这几个参数。
      // 放在摆动之后，保证同一帧里是情感值说了算；到期就撤掉，回到正常待机。
      if (poseValues && now < poseUntil) {
        for (const k in poseValues) setParam(k, poseValues[k]);
      } else if (poseValues) {
        clearPose();
      }
      // key 开关只在状态变化时落一次，不用每帧刷。
      if (keysDirty) {
        for (let i = 0; i < ALL_KEYS.length; i++) {
          setParam(ALL_KEYS[i], ALL_KEYS[i] === activeKey ? 1 : 0);
        }
        keysDirty = false;
      }
      setParam('ParamBreath', 0.15 + Math.sin(now / 2600) * 0.05);
    }, null, 25); // PIXI.UPDATE_PRIORITY.LOW：排在模型 update 之后，水印不会被 idle 拉回

    bindTouch();
    showHint('点我互动 · 长按对话', true);
    hideHintSoon(4600);

    // 开机小招手 + 之后小动作/大动作两层待机，避免长时间站着不动。
    if (motionEnabled) {
      setTimeout(() => {
        if (!destroyed) runAction({ group: 'wave', expr: 'happy', hold: 2400 });
      }, 1100);
      scheduleIdleBeat(2400);
      scheduleIdleBig(11000 + Math.random() * 6000);
    }

    callAndroid('onReady');
  }

  async function loadModel(path) {
    const sprite = new lib.Live2DSprite({ modelPath: path });
    app.stage.addChild(sprite);
    try {
      await sprite.ready;
      return sprite;
    } catch (e) {
      try { app.stage.removeChild(sprite); sprite.destroy(); } catch (ignored) { }
      throw e;
    }
  }

  function resizeStage() {
    if (!app || !app.renderer) return;
    const w = Math.max(1, stageEl.clientWidth);
    const h = Math.max(1, stageEl.clientHeight);
    if (Math.abs(app.screen.width - w) > 0.5 || Math.abs(app.screen.height - h) > 0.5) {
      app.renderer.resize(w, h);
    }
    const c = app.canvas || app.view;
    if (c) {
      c.style.width = w + 'px';
      c.style.height = h + 'px';
    }
  }

  // 从 Cubism 模型的实际 drawable 顶点求 alpha 包围盒；不同模型的画布留白差异很大，
  // 单看 canvas 尺寸会把艾莲这类大画布模型缩得很小。
  function modelAlphaBounds() {
    try {
      const wrapper = model && model._model;
      const cm = wrapper && (wrapper._model || wrapper);
      if (!cm || typeof cm.getDrawableCount !== 'function'
          || typeof cm.getDrawableVertexPositions !== 'function') return null;
      const n = cm.getDrawableCount();
      let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity;
      for (let i = 0; i < n; i++) {
        let op = 1;
        try { op = cm.getDrawableOpacity(i); } catch (e) { }
        if (!(op > 0.02)) continue;
        const v = cm.getDrawableVertexPositions(i);
        if (!v || v.length < 2) continue;
        for (let k = 0; k + 1 < v.length; k += 2) {
          const x = v[k], y = v[k + 1];
          if (!isFinite(x) || !isFinite(y)) continue;
          if (x < minX) minX = x;
          if (x > maxX) maxX = x;
          if (y < minY) minY = y;
          if (y > maxY) maxY = y;
        }
      }
      if (!isFinite(minX) || !isFinite(maxX) || !isFinite(minY) || !isFinite(maxY)) return null;
      return { x: minX, y: minY, w: maxX - minX, h: maxY - minY };
    } catch (e) {
      return null;
    }
  }

  function fit() {
    if (!app || !model) return;
    resizeStage();
    const W = Math.max(1, app.screen.width);
    const H = Math.max(1, app.screen.height);

    if (modelKind === 'deepseek') {
      // 大肥鱼在 700×1400 预览里的角色 alpha 包围盒，反算回模型本地坐标。
      // 直接按这个盒子拟合，任何 2×4 实际像素尺寸都能完整站进画面。
      const B = { x: 1247, y: 2345, w: 1505, h: 3204 };
      model.anchor.set(0, 0);
      const s = Math.min((W * 1.02) / B.w, (H * 0.96) / B.h);
      model.scale.set(s);
      // 尾巴向右伸，按整块 alpha 包围盒居中时主体会偏左；把主体往右补一点。
      const bodyBiasX = W * 0.045;
      model.position.set(W / 2 - (B.x + B.w / 2) * s + bodyBiasX, H * 0.04 - B.y * s);
    } else if (modelKind === 'ellen') {
      // 艾莲模型画布留白很大（5000×8000），直接按画布拟合会缩成小人。
      // 取实际 drawable 顶点包围盒，按大肥鱼同样的 alpha 盒子构图来摆。
      let size = null;
      try { size = model.getModelCanvasSize ? model.getModelCanvasSize() : null; } catch (e) { }
      const bw = size && size.width > 0 ? size.width : 2048;
      const bh = size && size.height > 0 ? size.height : 4096;
      // 画布 5000×8000 里有大量透明留白，直接按画布适配只有半截高。
      // 以画布为基准补 1.45 倍，脚底贴住舞台底部并给头顶留呼吸空间，避免耳朵/头发被切。
      const s = Math.min((W * 1.08) / bw, (H * 1.0) / bh) * 1.45;
      model.anchor.set(0.5, 1);
      model.scale.set(s);
      model.position.set(W / 2, H * 0.995);
      console.log('ellen fit canvas=' + Math.round(bw) + 'x' + Math.round(bh)
          + ' stage=' + W + 'x' + H + ' scale=' + s.toFixed(3));
    } else {
      // 旧模型回退：沿用 0.3.45 的构图
      const s = H / 4000;
      model.scale.set(s);
      model.anchor.set(0.5, 1);
      model.position.set(W / 2, H + H * 0.008);
    }
  }

  function setExpression(name, holdMs) {
    if (!model || !name) return;
    if (!expressionNames.has(name)) { console.warn('expression not found: ' + name); return; }
    clearTimeout(expressionTimer);
    try {
      model.setExpression({ expressionId: name });
    } catch (e) { console.warn('expression', name, e); return; }
    if (holdMs > 0) {
      expressionTimer = setTimeout(() => {
        if (destroyed) return;
        if (expressionNames.has('body_default')) setExpression('body_default', 0);
      }, holdMs);
    }
  }

  function playMotion(group, no, priority) {
    if (!model || !group) return Promise.resolve();
    // 任何显式动作都先暂停程序化待机摆动，避免头/身体被两层动画拉扯。
    gestureUntil = Math.max(gestureUntil,
      performance.now() + (MOTION_MS[group] || 1800) + 220);
    const p = lib && lib.Priority ? (priority == null ? lib.Priority.Normal : priority) : 2;
    try {
      const r = model.startMotion({ group, no: no || 0, priority: p });
      if (r && r.catch) r.catch(() => { });
      return r || Promise.resolve();
    } catch (e) {
      console.warn('motion', group, e);
      return Promise.resolve();
    }
  }

  // 关键词兜底：LLM 没给标签时（旧 prompt / 标签写坏）才走这里。
  // 判定完统一交给 applyEmotion，保证表情和动作成对，不再像以前那样各挑各的。
  function reactToReply(text) {
    if (!model) return;
    const t = String(text || '');
    let tag = '';
    if (/哭|呜|难过|委屈|对不起|失败|糟糕|完蛋/.test(t)) tag = 'sad';
    else if (/生气|哼|讨厌|不准|坏蛋|过分|不理你/.test(t)) tag = 'angry';
    else if (/害羞|脸红|人家|才不|别夸|不好意思/.test(t)) tag = 'shy';
    else if (/喜欢|爱你|比心|心动|贴贴/.test(t)) tag = 'love';
    else if (/惊|咦|诶|什么|真的|居然|没想到/.test(t)) tag = 'surprised';
    else if (/困|累|睡|加班|熬夜|没精神/.test(t)) tag = 'tired';
    else if (/哈|开心|好呀|棒|摸鱼|嘿嘿|不错/.test(t)) tag = 'happy';
    if (applyEmotion(tag)) {
        // 告别时挥手比情绪动作更贴切，覆盖掉映射表里的动作。
        if (/挥手|再见|拜拜|晚安/.test(t)) playMotion('wave', 0, lib ? lib.Priority.Force : 3);
        return;
    }

    // 一点线索都没有：只做轻微表情 + 一个小动作，不硬套情绪。
    setExpression(pick(['happy', 'smug', 'blush', 'lean']), 5600);
    playMotion(pick(MOTION_SAFE), 0, lib ? lib.Priority.Normal : 2);
  }

  function bindTouch() {
    let downX = 0, downY = 0, downAt = 0, moved = false, longFired = false, timer = 0;

    const cancelTimer = () => { clearTimeout(timer); timer = 0; };

    window.addEventListener('pointerdown', (e) => {
      if (e.button !== undefined && e.button !== 0) return;
      markActive(5000);
      downX = e.clientX; downY = e.clientY; downAt = performance.now();
      moved = false; longFired = false;
      cancelTimer();
      timer = setTimeout(() => {
        longFired = true;
        setExpression('happy', 2600);
        playMotion('wave', 0, lib ? lib.Priority.Normal : 2);
        callAndroid('onLongPress');
      }, 720);
    }, { passive: true });

    window.addEventListener('pointermove', (e) => {
      if (!downAt) return;
      if (Math.abs(e.clientX - downX) > 12 || Math.abs(e.clientY - downY) > 12) {
        moved = true;
        cancelTimer();
      }
    }, { passive: true });

    const end = (e) => {
      if (!downAt) return;
      const dt = performance.now() - downAt;
      downAt = 0;
      cancelTimer();
      if (longFired) return;
      if (moved || dt > 650) return;
      // 本地先播，Java 桥回调用 600ms 去重；点击不用等一个来回。
      playInteraction();
      callAndroid('onTap');
      hint.classList.add('hide');
    };

    window.addEventListener('pointerup', end, { passive: true });
    window.addEventListener('pointercancel', () => { downAt = 0; cancelTimer(); }, { passive: true });
    window.addEventListener('contextmenu', (e) => e.preventDefault());
  }

  function errText(e) {
    return e && e.message ? e.message : String(e);
  }

  function fail(message) {
    console.error(message);
    setBubble(message, 'error');
    callAndroid('onLoadError', message);
  }

  window.addEventListener('load', init);
})();

