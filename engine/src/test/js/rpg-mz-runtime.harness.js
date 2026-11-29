// RPG Maker MZ 运行时（TynMZ-0.2）的回归 harness。
//
// 与 rpg-save-identity.harness.js 的分工：那份只测 MV 的「这是不是本作存档」判定
// （v0/v1/v2 三种会话），本文件专测 MZ v2 会话的注入链与运行时补丁，两者互不依赖。
//
// 覆盖：
//   Skenario 8 — v0 遗留 hook（__rmmz__.js + __hook_rmmz_managers.js）的冒烟
//   Skenario 9 — v2 会话（assets/rpgmaker/mz/）的真实注入顺序与各项补丁
//     9c  Effekseer 闸门（auto/on/off 三档 + 静默桩保留 initRuntime）
//     9g  _stretchHeight 铺满 + 存档桥往返
//     9l  __dirname 契约
//     9m  超宽纹理降采样与帧坐标折算
//     9n  就绪探针真值表（用真的 vm 执行探针）
//
// 运行：node rpg-mz-runtime.harness.js（或 ./gradlew :engine:jsMzRuntimeHarness）
'use strict';

const nodeRequire = require;
const fs = nodeRequire('fs');
const path = nodeRequire('path');
const vm = nodeRequire('vm');

const ASSETS_DIR = path.join(__dirname, '..', '..', 'main', 'assets');
const RMMZ_HOOK_CODE = fs.readFileSync(path.join(ASSETS_DIR, '__rmmz__.js'), 'utf8');
const RMMZ_MANAGERS_HOOK_CODE = fs.readFileSync(path.join(ASSETS_DIR, '__hook_rmmz_managers.js'), 'utf8');
// MZ v2（TynMZ-0.2）会话专有资产
const MZ_V2_DIR = path.join(ASSETS_DIR, 'rpgmaker', 'mz');
const MZ_V2_HOOK_CODE = fs.readFileSync(path.join(MZ_V2_DIR, '__mz_hook.js'), 'utf8');
const MZ_V2_CORE_HOOK_CODE = fs.readFileSync(path.join(MZ_V2_DIR, '__mz_core_hook.js'), 'utf8');
const MZ_V2_MANAGERS_HOOK_CODE = fs.readFileSync(path.join(MZ_V2_DIR, '__mz_managers_hook.js'), 'utf8');
// MZ 1.2+ 的 main.js 会调 nw.Window.get().on(...)，垫片缺事件接口就整套黑屏
const NWJS_POLYFILL_CODE = fs.readFileSync(path.join(ASSETS_DIR, 'rpgmaker', '__nwjs_polyfill.js'), 'utf8');

let failed = 0;
function check(name, cond, detail) {
    if (cond && typeof cond.then === 'function') {
        failed++;
        console.log('  FAIL  ' + name + ' -> assertion passed a Promise; await it first');
        return;
    }
    if (cond) {
        console.log('  PASS  ' + name);
    } else {
        failed++;
        console.log('  FAIL  ' + name + (detail !== undefined ? ' -> ' + detail : ''));
    }
}

function createSaveBridgeMock(initialStore) {
    const store = Object.assign({}, initialStore || {});
    return {
        _store: store,
        _calls: [],
        Save(key, data) {
            this._calls.push(['Save', key]);
            store[String(key)] = String(data);
            return true;
        },
        Load(key) {
            this._calls.push(['Load', key]);
            return Object.prototype.hasOwnProperty.call(store, String(key)) ? store[String(key)] : null;
        },
        Exists(key) {
            this._calls.push(['Exists', key]);
            return Object.prototype.hasOwnProperty.call(store, String(key));
        },
        Remove(key) {
            this._calls.push(['Remove', key]);
            delete store[String(key)];
            return true;
        },
    };
}

async function runTests() {    console.log('\n== Skenario 8: Smoke test hook RPG Maker MZ (__rmmz__.js + __hook_rmmz_managers.js) ==');
    {
        const saveDataManager = createSaveBridgeMock();
        const sandbox = {
            console,
            document: { body: { parentNode: { style: {} } } },
            saveDataManager,
            StorageManager: {
                objectToJson: (obj) => Promise.resolve(JSON.stringify(obj)),
                jsonToObject: (json) => Promise.resolve(JSON.parse(json)),
            },
            SceneManager: {},
        };
        sandbox.window = sandbox;
        sandbox.globalThis = sandbox;
        const context = vm.createContext(sandbox);
        vm.runInContext(RMMZ_HOOK_CODE, context, { filename: '__rmmz__.js' });
        vm.runInContext(RMMZ_MANAGERS_HOOK_CODE, context, { filename: '__hook_rmmz_managers.js' });

        await sandbox.StorageManager.saveObject('global', { version: 1, title: 'MZ Save' });
        const exists = sandbox.StorageManager.exists('global');
        const loaded = await sandbox.StorageManager.loadObject('global');
        let missingRejected = false;
        try {
            await sandbox.StorageManager.loadObject('missing');
        } catch (err) {
            missingRejected = String(err.message || err).indexOf('Savefile not found') >= 0;
        }
        check(
            'Hook MZ berjalan normal dan independen dari DataManager MV',
            sandbox.document.body.parentNode.style.overflow === 'hidden' &&
                sandbox.SceneManager.isGameActive() === true &&
                exists === true &&
                loaded &&
                loaded.title === 'MZ Save' &&
                missingRejected,
        );
    }

    console.log('\n== Skenario 9: Hook RPG Maker MZ v2 (TynMZ-0.2, assets/rpgmaker/mz/) ==');
    {
        // 按真实注入顺序仿真 MZ 1.1.0 的加载链：
        //   </head> 前（earlyHtml）  → 会话配置 + Effekseer 桩
        //   </body> 前（lateHook）   → __mz_hook.js
        //   main.js 动态插入          → effekseer.min.js → rmmz_core.js(+core hook)
        //                                → rmmz_managers.js(+managers hook)
        // lateHook 求值时 Graphics/SceneManager 都还不存在，这是关键时序。
        const makeMzV2Env = (sessionCfg) => {
            const saveDataManager = createSaveBridgeMock();
            const timers = [];
            const intervals = [];
            const sandbox = {
                console,
                setTimeout: (fn) => { timers.push(fn); return timers.length; },
                clearTimeout: () => {},
                // 基础层 polyfill 里 pinIsNwjs 用了 setInterval；缺它会在求值期直接 ReferenceError
                setInterval: (fn) => { intervals.push(fn); return intervals.length; },
                clearInterval: () => {},
                saveDataManager,
                StorageManager: {
                    objectToJson: (obj) => Promise.resolve(JSON.stringify(obj)),
                    jsonToObject: (json) => Promise.resolve(JSON.parse(json)),
                },
                document: {
                    body: { parentNode: { style: {} } },
                    documentElement: { clientHeight: 720, clientWidth: 1280 },
                    // 降采样路径要建 canvas：给出最小可用实现（只记录尺寸与 drawImage）
                    createElement: function (tag) {
                        if (tag !== 'canvas') return { style: {} };
                        var el = {
                            width: 0,
                            height: 0,
                            __drawn: null,
                            getContext: function (ctxType) {
                                if (ctxType === '2d') {
                                    return {
                                        imageSmoothingEnabled: false,
                                        imageSmoothingQuality: 'low',
                                        drawImage: function (src, dx, dy, dw, dh) {
                                            el.__drawn = { src: src, dw: dw, dh: dh };
                                        },
                                    };
                                }
                                // webgl：用于探 MAX_TEXTURE_SIZE
                                return {
                                    getParameter: function (p) { return p === 0x0D33 ? 4096 : 0; },
                                    getExtension: function () { return null; },
                                };
                            },
                        };
                        return el;
                    },
                },
                navigator: { userAgent: 'Mozilla/5.0 (Linux; Android 13) Chrome/124.0.0.0 Mobile' },
            };
            // 基础层 polyfill 会注册 window/document 事件：订阅表要能接收
            sandbox.addEventListener = function (type, fn) {
                (sandbox.__listeners = sandbox.__listeners || {});
                (sandbox.__listeners[type] = sandbox.__listeners[type] || []).push(fn);
            };
            sandbox.removeEventListener = function () {};
            sandbox.dispatchEvent = function () { return true; };
            sandbox.document.addEventListener = sandbox.addEventListener;
            sandbox.document.removeEventListener = sandbox.removeEventListener;
            sandbox.window = sandbox;
            sandbox.globalThis = sandbox;
            if (sessionCfg) sandbox.__tyranorRpg = sessionCfg;
            const context = vm.createContext(sandbox);
            return {
                sandbox,
                runCode: (code, filename) => vm.runInContext(code, context, { filename }),
                drainTimers: () => { while (timers.length) timers.shift()(); },
            };
        };

        // --- 9a: effekseer:false —— 桩必须拦住库的自我赋值 ---
        // 注意：桩**不是**让全局变 undefined。MZ 的 main.js 会无判空地调
        // effekseer.initRuntime(...)，undefined 会在那行抛错、启动断在 SceneManager.run
        // 之前（详见 9k）。正确形态是「带 initRuntime 的静默桩」。
        const blocked = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: false, audioStreaming: true });
        blocked.runCode(RpgEffekseerGateStubSource(), 'earlyHtml-stub.js');
        // effekseer.min.js 求值时的自我赋值（IIFE 形态，挂到全局）
        blocked.runCode('window.effekseer = { createContext: function () { return {}; } };', 'effekseer.min.js');
        check(
            '9a effekseer:false 时全局保留静默桩（不被库的自我赋值覆盖）',
            blocked.sandbox.effekseer &&
                typeof blocked.sandbox.effekseer.initRuntime === 'function' &&
                blocked.sandbox.effekseer.createContext() === null,
        );

        // --- 9b: lateHook 在 Graphics 尚未定义时不得抛错，且稍后能装上兜底 ---
        let lateHookThrew = null;
        try {
            blocked.runCode(MZ_V2_HOOK_CODE, '__mz_hook.js');
        } catch (err) {
            lateHookThrew = err;
        }
        check(
            '9b lateHook 在 Graphics 未定义时求值不抛错（MZ 的 rmmz_core.js 由 main.js 动态插入）',
            lateHookThrew === null,
            lateHookThrew ? String(lateHookThrew.message || lateHookThrew) : undefined,
        );
        check(
            '9b lateHook 已把 overflow 处理到位（v0 hook 的既有契约）',
            blocked.sandbox.document.body.parentNode.style.overflow === 'hidden',
        );

        // rmmz_core.js 稍后求值：Graphics / SceneManager 出现
        blocked.runCode(
            'window.Graphics = { _createEffekseerContext: function () { this._effekseer = "real"; } };\n' +
            'window.SceneManager = { isGameActive: function () { return !!(window.top && window.top.document.hasFocus()); } };',
            'rmmz_core.js',
        );
        blocked.drainTimers();
        blocked.sandbox.Graphics._createEffekseerContext();
        check(
            '9b Graphics 出现后 lateHook 兜底生效（_effekseer 保持 null）',
            blocked.sandbox.Graphics._effekseer === null,
        );

        // --- 9c: effekseer 未关闭时不得装桩（默认放行） ---
        const allowed = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true });
        allowed.runCode(RpgEffekseerGateStubSource(), 'earlyHtml-stub.js');
        allowed.runCode('window.effekseer = { createContext: function () { return "ctx"; } };', 'effekseer.min.js');
        // 只断言「不是 undefined」不够：静默桩也会提供对象，误装时测试照样通过。
        // 断言拿到的是**游戏实现本身**（createContext 返回它自己的 "ctx"）。
        check(
            '9c effekseer:true 时保留游戏实现（不是静默桩）',
            allowed.sandbox.effekseer && allowed.sandbox.effekseer.createContext() === 'ctx',
        );

        // --- 9d: 缺 VorbisDecoder 时不改写 _shouldUseDecoder（否则 BGM 全哑） ---
        const noDecoder = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
        noDecoder.runCode(
            'window.Utils = { canPlayOgg: function () { return false; } };\n' +
            'window.WebAudio = function () {};\n' +
            'WebAudio.prototype._shouldUseDecoder = function () { return false; };',
            'rmmz_core.js',
        );
        noDecoder.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
        check(
            '9d 缺 VorbisDecoder 时保持原实现（不能把 BGM 钉哑）',
            noDecoder.sandbox.WebAudio.prototype._shouldUseDecoder() === false,
        );

        // --- 9e: 有 VorbisDecoder 且开关开 → 钉成流式解码 ---
        const streaming = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
        streaming.runCode(
            'window.VorbisDecoder = function () {};\n' +
            'window.Utils = { canPlayOgg: function () { return true; } };\n' +
            'window.WebAudio = function () {};\n' +
            'WebAudio.prototype._shouldUseDecoder = function () { return !Utils.canPlayOgg() && typeof VorbisDecoder === "function"; };',
            'rmmz_core.js',
        );
        streaming.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
        check(
            '9e 有 VorbisDecoder 时 _shouldUseDecoder 恒为 true（流式解码）',
            streaming.sandbox.WebAudio.prototype._shouldUseDecoder() === true,
        );

        // --- 9f: audioStreaming:false 时不改写 ---
        const noStreaming = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: false });
        noStreaming.runCode(
            'window.VorbisDecoder = function () {};\n' +
            'window.Utils = { canPlayOgg: function () { return true; } };\n' +
            'window.WebAudio = function () {};\n' +
            'WebAudio.prototype._shouldUseDecoder = function () { return false; };',
            'rmmz_core.js',
        );
        noStreaming.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
        check(
            '9f audioStreaming:false 时不动 _shouldUseDecoder',
            noStreaming.sandbox.WebAudio.prototype._shouldUseDecoder() === false,
        );

        // --- 9h: 桩生效时 MZ 仍必须能启动到 SceneManager.run ---
        // 真实 main.js（MZ 1.9.0）在 SceneManager.run 之前会调
        // effekseer.initRuntime(wasm, onLoad, onError)，**且没有判空**；
        // onLoad 是进入 SceneManager.run 的唯一入口。桩必须保留 initRuntime 并
        // 按成功路径回调，否则启动链断在这行、页面黑屏。
        {
            const boot = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: false, audioStreaming: true });
            boot.runCode(RpgEffekseerGateStubSource(), 'earlyHtml-stub.js');
            // effekseer.min.js 求值（IIFE 形态，自我赋值被桩吞掉）
            boot.runCode('window.effekseer = { createContext: function () { return {}; } };', 'effekseer.min.js');
            boot.runCode(
                'window.__bootLog = [];\n' +
                'window.__sceneRan = false;\n' +
                'window.SceneManager = { run: function () { window.__sceneRan = true; } };\n' +
                'try {\n' +
                '  effekseer.initRuntime("js/libs/effekseer.wasm",\n' +
                '    function () { window.__bootLog.push("onLoad"); window.SceneManager.run(); },\n' +
                '    function () { window.__bootLog.push("onError"); });\n' +
                '} catch (e) { window.__bootLog.push("threw:" + e.message); }',
                'main.js',
            );
            check(
                '9h 桩生效时启动链不抛错，SceneManager.run 仍被调用',
                boot.sandbox.__sceneRan === true &&
                    boot.sandbox.__bootLog.length === 1 &&
                    boot.sandbox.__bootLog[0] === 'onLoad',
                JSON.stringify(boot.sandbox.__bootLog) + ' sceneRan=' + String(boot.sandbox.__sceneRan),
            );
        }

        // --- 9i: MZ 1.2.0 的 main.js 会调 nw.Window.get().on('close', ...) ---
        // 真机症状：Main.run() 第一句就抛
        //   TypeError: nw.Window.get(...).on is not a function
        // 于是 loadMainScripts() 从未执行，rmmz_core.js 一个请求都没发出，页面永远黑屏
        // （只有阶段 H 的 15s 超时把黑屏揭开）。基础层 nw.gui 的 winStub 缺 .on。
        {
            const win = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            // 只加载基础层 —— 真机上 v2 层虽然也在，但 nw.gui 的 winStub 由基础层创建
            win.runCode(NWJS_POLYFILL_CODE, '__nwjs_polyfill.js');
            let stubOk = false;
            let detail = '';
            try {
                const w = win.sandbox.nw.Window.get();
                stubOk = typeof w.on === 'function' && typeof w.removeListener === 'function';
                if (!stubOk) {
                    detail = 'on=' + typeof w.on + ' removeListener=' + typeof w.removeListener;
                } else {
                    // NW.js 的语义：on/once/removeListener 都要能链式调用且不抛
                    let fired = 0;
                    w.on('close', function () { fired++; });
                    w.once('close', function () { fired++; });
                    w.emit('close');
                    stubOk = fired === 2;
                    detail = 'close handlers fired=' + fired;
                }
            } catch (err) {
                stubOk = false;
                detail = String(err && err.message || err);
            }
            check(
                '9i nw.Window.get() 必须提供 on/once/removeListener/emit（MZ 1.2 main.js 的 hookNwjsClose）',
                stubOk,
                detail,
            );
        }

        // --- 9j: 按 MZ 1.2.0 的 Main.run() 顺序跑一遍，确认能走到脚本加载 ---
        // 依真机日志回推的调用序：Main.run() → hookNwjsClose()（nw.Window.get().on）
        // → showLoadingSpinner() → testXhr() → loadMainScripts()。
        // 任何一步抛错，loadMainScripts 就不会执行，页面永远不会有 rmmz_core.js 请求。
        {
            const boot = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            boot.runCode(NWJS_POLYFILL_CODE, '__nwjs_polyfill.js');
            const result = boot.runCode(`
                window.__bootTrace = [];
                var Main = function () { this.xhrSucceeded = false; this.loadCount = 0; };
                Main.prototype.run = function () {
                    this.hookNwjsClose();
                    this.showLoadingSpinner();
                    this.testXhr();
                    this.loadMainScripts();
                };
                Main.prototype.hookNwjsClose = function () {
                    if (typeof nw === "undefined" || !nw.Window) return;
                    var win = nw.Window.get();
                    win.on("close", function () { window.__bootTrace.push("close-hook"); });
                };
                Main.prototype.showLoadingSpinner = function () { window.__bootTrace.push("spinner"); };
                Main.prototype.testXhr = function () { window.__bootTrace.push("xhr"); };
                Main.prototype.loadMainScripts = function () { window.__bootTrace.push("loadScripts"); };
                try {
                    new Main().run();
                    String(window.__bootTrace.join(","));
                } catch (e) {
                    "threw:" + e.message;
                }
            `, 'main.js');
            check(
                '9j MZ 1.2 的 Main.run() 全程不抛错并走到 loadMainScripts',
                result === 'spinner,xhr,loadScripts',
                String(result),
            );
            // 关闭事件也要能真的派发（用户按返回键时游戏靠它存盘/退出）
            const emitted = boot.runCode(`
                (function () {
                    try { nw.Window.get().emit("close"); } catch (e) { return "emit-threw:" + e.message; }
                    return String(window.__bootTrace.join(","));
                })()
            `, 'close.js');
            check(
                '9j nw.Window.get().emit("close") 能派发到已注册的处理器',
                emitted === 'spinner,xhr,loadScripts,close-hook',
                String(emitted),
            );
        }

        // --- 9k: 按这台设备上真实的 MZ 1.9.0 main.js 跑启动链 ---
        // 真实 main.js 的两处坑（Huntsman，v1.9.0）：
        //   :62  nw.Window.get().on("close", ...)     —— 缺 .on 会在 run() 里直接抛
        //   :145 effekseer.initRuntime(wasm, onLoad, onError) —— **无判空**
        // 若桩把 window.effekseer 置成 undefined，145 行必抛 → onLoad 不会被调用
        // → SceneManager.run 永不执行 → 黑屏。所以桩必须是「带 initRuntime 的静默实现」，
        // 并且要主动回调 onLoad，让游戏照常启动，只是没有粒子。
        {
            const boot = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: false, audioStreaming: true });
            boot.runCode(NWJS_POLYFILL_CODE, '__nwjs_polyfill.js');
            boot.runCode(RpgEffekseerGateStubSource(), 'earlyHtml-stub.js');
            const trace = boot.runCode(`
                window.__trace = [];
                window.SceneManager = { run: function () { window.__trace.push("sceneRun"); } };
                // 模拟 effekseer.min.js 求值：它会给 window.effekseer 赋值
                try {
                    window.effekseer = {
                        createContext: function () { return { init: function () {}, setRestorationOfStatesFlag: function () {} }; },
                        initRuntime: function (url, onLoad) {
                            window.__trace.push("initRuntime:" + url);
                            if (typeof onLoad === "function") onLoad();
                        }
                    };
                } catch (e) { window.__trace.push("assign-threw:" + e.message); }

                // 真实 MZ 1.9 main.js 的启动链（去掉 DOM 部分）
                try {
                    if (typeof nw === "object") {
                        nw.Window.get().on("close", function () { nw.App.quit(); });
                        window.__trace.push("closeHook");
                    }
                    // :142-146 initEffekseerRuntime —— 无判空
                    effekseer.initRuntime("js/libs/effekseer.wasm",
                        function () { window.__trace.push("onLoad"); window.SceneManager.run(); },
                        function () { window.__trace.push("onError"); });
                } catch (e) {
                    window.__trace.push("threw:" + e.message);
                }
                String(window.__trace.join(","));
            `, 'main.js');
            check(
                '9k Effekseer 桩生效时 MZ 1.9 的启动链仍走到 SceneManager.run（initRuntime 无判空）',
                trace.indexOf('closeHook') >= 0 && trace.indexOf('onLoad') >= 0 && trace.indexOf('threw:') < 0,
                String(trace),
            );
            // 桩生效时仍不能真的创建 Effekseer context（那才是会杀进程的 WASM 实例化）
            const ctx = boot.runCode(`
                (function () {
                    try {
                        var g = window.effekseer;
                        if (!g) return "no-global";
                        if (typeof g.createContext !== "function") return "no-createContext";
                        var c = g.createContext();
                        return c ? "created" : "null";
                    } catch (e) { return "threw:" + e.message; }
                })()
            `, 'ctx.js');
            check(
                '9k 桩生效时不创建 Effekseer context（阻止 WASM 实例化）',
                ctx === 'null' || ctx === 'no-createContext',
                String(ctx),
            );
        }

        // --- 9l: 插件的 playtest 探测必须为 false ---
        // 真实样本（Huntsman，插件 mz3d.js:6986）用
        //   typeof process === 'object' && Object.prototype.toString.call(process) === '[object process]'
        // 判断是否处在 NW.js playtest：为真时会走 fs.promises.writeFile 往
        // global.__dirname 写文件（save/load 的调试数据）。垫片的 process 是普通对象，
        // 得到 "[object Object]" → false，写盘分支不会被走到。
        // 这是**有意**的：既避免往游戏目录写调试文件，也让这类插件的写路径在只读场景下不报错。
        {
            const env = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            env.runCode(NWJS_POLYFILL_CODE, '__nwjs_polyfill.js');
            const probe = env.runCode(`
                String(
                    typeof process === 'object' &&
                    Object.prototype.toString.call(process) === '[object process]'
                )
            `, 'playtest-probe.js');
            check(
                '9l 插件用 [object process] 探测 playtest 时必须判为 false（否则会往游戏目录写调试文件）',
                probe === 'false',
                String(probe),
            );
            // 顺带确认 global.__dirname 存在：mz3d 的 path.resolve(global.__dirname, ...) 依赖它
            const hasDirname = env.runCode('String(typeof global.__dirname === "string" && global.__dirname.length > 0)', 'dirname.js');
            check('9l global.__dirname 必须是可用的字符串路径', hasDirname === 'true', String(hasDirname));
        }

        // --- 9m: 超出 GPU 纹理上限的图必须降采样，而不是上传失败 ---
        // 真实样本（まもの博物館）：542 张图里 156 张宽度 > 4096、130 张 > 8192，
        // 最大 15400x1000。WebGL 的 texImage2D 对超过 GL_MAX_TEXTURE_SIZE 的图直接
        // 报 INVALID_VALUE 并丢弃，表现为「部分画面不显示」（真机日志
        // 11_28-19-34-33_667.log：「WebGL: INVALID_VALUE: texImage2D: width or height
        // out of range」）。必须在 _createBaseTexture 阶段按比例缩到上限内，
        // 并把缩放比记回 Bitmap，让 _createBaseTexture 之后的绘制仍按原尺寸布局。
        {
            const env = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            env.runCode(
                'window.PIXI = { BaseTexture: function (src, opts) { this.source = src; this.width = src.width; this.height = src.height; this.scaleMode = opts && opts.scaleMode; } };\n' +
                'window.Graphics = { width: 816, height: 624, _app: {}, frameCount: 0, _stretchHeight: function () { return 624; } }; \n' +
                'window.Bitmap = function () { this._image = null; this._url = ""; };\n' +
                'Bitmap.prototype._createBaseTexture = function (source) { this._baseTexture = new PIXI.BaseTexture(source); return this._baseTexture; };\n' +
                'window.Utils = window.Utils || {};\n' +
                '// 探到 GPU 上限：真机上由 gl.getParameter(gl.MAX_TEXTURE_SIZE) 给出\n' +
                'window.__tyranorMaxTexture = 4096;',
                'stubs.js',
            );
            env.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
            // 模拟一张 15400x1000 的原图：降采样后必须 <= 上限且保持宽高比
            const result = env.runCode(`
                (function () {
                    var bmp = new Bitmap();
                    var fakeImage = { width: 15400, height: 1000, naturalWidth: 15400, naturalHeight: 1000, complete: true };
                    bmp._image = fakeImage;
                    bmp._createBaseTexture(fakeImage);
                    var bt = bmp._baseTexture;
                    return JSON.stringify({
                        w: bt.width, h: bt.height,
                        ratio: bmp._tyranorTextureScale || 1,
                        pass: bt.width <= 4096 && bt.height <= 4096
                    });
                })()
            `, 'downscale.js');
            let parsed = null;
            try { parsed = JSON.parse(result); } catch (e) { parsed = null; }
            check(
                '9m 超出纹理上限的图按比例降采样（15400x1000 → <= 4096）',
                parsed && parsed.pass === true,
                String(result),
            );
            check(
                '9m 降采样保持宽高比（15400:1000 → 约 15.4:1）',
                parsed && Math.abs((parsed.w / parsed.h) - 15.4) < 0.1,
                parsed ? `${parsed.w}x${parsed.h}` : String(result),
            );
            // 未超限的图不能被无谓缩小（会白白损失清晰度）
            const small = env.runCode(`
                (function () {
                    var bmp = new Bitmap();
                    var fakeImage = { width: 800, height: 600, naturalWidth: 800, naturalHeight: 600, complete: true };
                    bmp._image = fakeImage;
                    bmp._createBaseTexture(fakeImage);
                    return JSON.stringify({ w: bmp._baseTexture.width, h: bmp._baseTexture.height, ratio: bmp._tyranorTextureScale || 1 });
                })()
            `, 'small.js');
            check(
                '9m 未超限的图保持原尺寸（不做无谓降采样）',
                small.indexOf('"w":800') >= 0 && small.indexOf('"h":600') >= 0,
                String(small),
            );

            // 帧折算必须在 `_refresh`（采样那一刻），不是 `setFrame`：
            //  - `_frame` 同时是逻辑尺寸（Sprite.width/height 读它），改写会让显示变小；
            //  - `setFrame` 常在图片加载前调用（此时无缩放比），加载后 `_onBitmapLoad`
            //    直接 `_refresh()`，不经过 `setFrame`。
            const frameEnv = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            frameEnv.runCode(
                'window.PIXI = { BaseTexture: function (src) { this.source = src; this.width = src.width; this.height = src.height; } };\n' +
                'window.Graphics = { width: 816, height: 624, _app: {} };\n' +
                'window.Bitmap = function () { this._image = null; };\n' +
                'Bitmap.prototype._createBaseTexture = function (source) { this._baseTexture = new PIXI.BaseTexture(source); this._baseTexture.width = source.width; this._baseTexture.height = source.height; };\n' +
                'window.Sprite = function () { this._bitmap = null; this._frame = { x: 0, y: 0, width: 0, height: 0 }; this.sampled = []; };\n' +
                'Sprite.prototype.setFrame = function (x, y, w, h) { this._frame.x = x; this._frame.y = y; this._frame.width = w; this._frame.height = h; this._refresh(); };\n' +
                // 记录采样时读到的帧 = 真正交给 PIXI 的坐标
                'Sprite.prototype._refresh = function () { this.sampled.push([this._frame.x, this._frame.y, this._frame.width, this._frame.height]); };',
                'stubs.js',
            );
            frameEnv.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
            const frameOut = frameEnv.runCode(`
                (function () {
                    var fakeImage = { width: 15400, height: 1000, naturalWidth: 15400, naturalHeight: 1000, complete: true };
                    var bmp = new Bitmap();
                    bmp._image = fakeImage;
                    Object.defineProperty(bmp, "width", { get: function () { return fakeImage.width; } });
                    Object.defineProperty(bmp, "height", { get: function () { return fakeImage.height; } });
                    bmp._createBaseTexture(fakeImage);
                    var sp = new Sprite();
                    sp._bitmap = bmp;
                    sp.setFrame(0, 0, bmp.width, bmp.height);
                    var bt = bmp._baseTexture;
                    var sampled = sp.sampled[0];
                    return JSON.stringify({
                        sampled: sampled,
                        logical: [sp._frame.width, sp._frame.height],
                        texture: [bt.width, bt.height],
                        fits: sampled[2] <= bt.width && sampled[3] <= bt.height,
                    });
                })()
            `, 'frame.js');
            let f = null;
            try { f = JSON.parse(frameOut); } catch (e) { f = null; }
            check(
                '9m 采样时帧坐标折算到纹理尺寸内（不触发 PIXI 的越界抛错）',
                f && f.fits === true,
                String(frameOut),
            );
            check(
                '9m 逻辑帧保持原图尺寸（Sprite 显示尺寸不变）',
                f && f.logical[0] === 15400 && f.logical[1] === 1000,
                f ? String(f.logical) : String(frameOut),
            );

            // 加载完成后的刷新路径（`_onBitmapLoad` → `_refresh`）也必须折算：
            // 这条路径不经过 setFrame，只补 setFrame 会在这里失效。
            const lateLoad = frameEnv.runCode(`
                (function () {
                    var fakeImage = { width: 15400, height: 1000, naturalWidth: 15400, naturalHeight: 1000, complete: true };
                    var bmp = new Bitmap();
                    bmp._image = fakeImage;
                    Object.defineProperty(bmp, "width", { get: function () { return fakeImage.width; } });
                    Object.defineProperty(bmp, "height", { get: function () { return fakeImage.height; } });
                    bmp._createBaseTexture(fakeImage);
                    var sp = new Sprite();
                    sp._bitmap = bmp;
                    sp._frame.x = 0; sp._frame.y = 0;
                    sp._frame.width = 15400; sp._frame.height = 1000;
                    // 只调刷新（模拟 _onBitmapLoad），不经过 setFrame
                    sp._refresh();
                    var s = sp.sampled[sp.sampled.length - 1];
                    return JSON.stringify({ sampled: s, fits: s[2] <= bmp._baseTexture.width && s[3] <= bmp._baseTexture.height });
                })()
            `, 'lateload.js');
            let ll = null;
            try { ll = JSON.parse(lateLoad); } catch (e) { ll = null; }
            check(
                '9m 加载完成后的 _refresh 也折算（不只 setFrame）',
                ll && ll.fits === true,
                String(lateLoad),
            );

            // **可变画布必须豁免**：MZ 的 _createCanvas 先建纹理、后 drawImage，
            // 复制一份会让纹理永远停在空白副本上。
            const canvasCase = frameEnv.runCode(`
                (function () {
                    var fakeCanvas = { width: 15400, height: 1000, getContext: function () { return {}; } };
                    var bmp = new Bitmap();
                    bmp._createBaseTexture(fakeCanvas);
                    return JSON.stringify({
                        isCanvasSource: bmp._baseTexture.source === fakeCanvas,
                        scale: bmp._tyranorTextureScale || 1,
                    });
                })()
            `, 'canvas.js');
            let cc = null;
            try { cc = JSON.parse(canvasCase); } catch (e) { cc = null; }
            check(
                '9m 可变画布不降采样（纹理仍指向原画布，后续绘制才可见）',
                cc && cc.isCanvasSource === true && cc.scale === 1,
                String(canvasCase),
            );

            // TilingSprite 是**另一套** _refresh 实现（图块集走它），超限时同样要折算。
            // 必须在装 hook 之前就把 TilingSprite 定义好，否则补丁打不上而测试仍"通过"
            // ——那样的断言删掉生产补丁也不会失败，等于没测。
            const tilingEnv = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            tilingEnv.runCode(
                'window.PIXI = { BaseTexture: function (src) { this.source = src; this.width = src.width; this.height = src.height; } };\n' +
                'window.Bitmap = function () { this._image = null; };\n' +
                'Bitmap.prototype._createBaseTexture = function (source) { this._baseTexture = new PIXI.BaseTexture(source); this._baseTexture.width = source.width; this._baseTexture.height = source.height; };\n' +
                // 仿 MZ 的 TilingSprite._refresh：把 _frame 原样交给 texture.frame（越界就抛）
                'window.TilingSprite = function () { this._bitmap = null; this._frame = { x: 0, y: 0, width: 0, height: 0 }; this.sampled = null; };\n' +
                'TilingSprite.prototype.setFrame = function (x, y, w, h) { this._frame.x = x; this._frame.y = y; this._frame.width = w; this._frame.height = h; this._refresh(); };\n' +
                'TilingSprite.prototype._refresh = function () { this.sampled = [this._frame.x, this._frame.y, this._frame.width, this._frame.height]; };',
                'stubs.js',
            );
            tilingEnv.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
            const tiling = tilingEnv.runCode(`
                (function () {
                    var fakeImage = { width: 15400, height: 1000, naturalWidth: 15400, naturalHeight: 1000, complete: true };
                    var bmp = new Bitmap();
                    bmp._image = fakeImage;
                    Object.defineProperty(bmp, "width", { get: function () { return fakeImage.width; } });
                    Object.defineProperty(bmp, "height", { get: function () { return fakeImage.height; } });
                    bmp._createBaseTexture(fakeImage);
                    var ts = new TilingSprite();
                    ts._bitmap = bmp;
                    ts.setFrame(0, 0, 15400, 1000);
                    var s = ts.sampled;
                    return JSON.stringify({
                        sampled: s,
                        texture: [bmp._baseTexture.width, bmp._baseTexture.height],
                        fits: s && s[2] <= bmp._baseTexture.width && s[3] <= bmp._baseTexture.height,
                    });
                })()
            `, 'tiling.js');
            let t = null;
            try { t = JSON.parse(tiling); } catch (e) { t = null; }
            check(
                '9m TilingSprite 采样时也折算（图块集走这条路径，不能只补 Sprite）',
                t && t.fits === true,
                String(tiling),
            );


        // --- 9m2: texture.orig 在折算后被还原成逻辑尺寸 ---
        {
            const env2 = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            env2.runCode(
                'window.PIXI = { BaseTexture: function (src) { this.source = src; this.width = src.width; this.height = src.height; } };\n' +
                'window.Bitmap = function () { this._image = null; };\n' +
                'Bitmap.prototype._createBaseTexture = function (source) { this._baseTexture = new PIXI.BaseTexture(source); this._baseTexture.width = source.width; this._baseTexture.height = source.height; };\n' +
                'window.Sprite = function () { this._bitmap = null; };\n' +
                // PIXI 的 Rectangle：补丁会用 new Rectangle(...) 给 orig 独立矩形
                'window.Rectangle = function (x, y, width, height) { this.x = x; this.y = y; this.width = width; this.height = height; };\n' +
                // 仿 PIXI 的真实行为：设 frame 时若 !trim && !rotate 就 orig = frame（同一对象）
                'Sprite.prototype._refresh = function () {\n' +
                '  var r = new Rectangle(this._frame.x, this._frame.y, this._frame.width, this._frame.height);\n' +
                '  this.texture.frame = r;\n' +
                '  if (!this.texture.trim && !this.texture.rotate) this.texture.orig = r;\n' +
                '};',
                'stubs.js',
            );
            env2.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
            const out = env2.runCode(`
                (function () {
                    var fakeImage = { width: 15400, height: 1000, naturalWidth: 15400, naturalHeight: 1000, complete: true };
                    var bmp = new Bitmap();
                    bmp._image = fakeImage;
                    Object.defineProperty(bmp, "width", { get: function () { return fakeImage.width; } });
                    Object.defineProperty(bmp, "height", { get: function () { return fakeImage.height; } });
                    bmp._createBaseTexture(fakeImage);
                    var sp = new Sprite();
                    sp._bitmap = bmp;
                    sp.texture = { orig: { x:0,y:0,width:1000,height:1000 }, frame: null };
                    sp._frame = { x: 0, y: 0, width: 1000, height: 1000 };
                    sp._refresh();
                    return JSON.stringify({
                        orig: [sp.texture.orig.width, sp.texture.orig.height],
                        frameAfter: [sp._frame.width, sp._frame.height],
                        frameW: sp.texture.frame ? sp.texture.frame.width : -1,
                        frameH: sp.texture.frame ? sp.texture.frame.height : -1,
                        textureW: bmp._baseTexture.width,
                    });
                })()
            `, 'orig.js');
            let o = null;
            try { o = JSON.parse(out); } catch (e) { o = null; }
            check(
                '9m2 texture.orig 还原成逻辑尺寸（否则超限图会一直按缩小尺寸绘制）',
                o && o.orig[0] === 1000 && o.orig[1] === 1000,
                String(out),
            );
            check(
                '9m2 逻辑帧仍是原图尺寸',
                o && o.frameAfter[0] === 1000 && o.frameAfter[1] === 1000,
                String(out),
            );
            // PIXI 的 `this.orig = frame` 是同一个对象引用：原地改 orig 会连带改掉
            // 采样矩形 texture.frame，采样范围超出缩小后的底图。必须用独立矩形。
            check(
                '9m2 texture.frame 保持缩小后的采样范围（不与 orig 共用矩形）',
                o && o.frameW === 265 && o.frameH === 265,
                o ? `frameW=${o.frameW} frameH=${o.frameH}` : String(out),
            );

            // **精确覆盖评论指出的分支**：若 `_refresh` 复用同一个矩形对象
            // （`texture.orig === prevOrig`，PIXI 的 `this.orig = frame` 在某些
            // 实现里就是复用），原地改 `orig.width` 会连带改掉采样矩形。
            const shared = env2.runCode(`
                (function () {
                    var fakeImage = { width: 15400, height: 1000, naturalWidth: 15400, naturalHeight: 1000, complete: true };
                    var bmp = new Bitmap();
                    bmp._image = fakeImage;
                    Object.defineProperty(bmp, "width", { get: function () { return fakeImage.width; } });
                    Object.defineProperty(bmp, "height", { get: function () { return fakeImage.height; } });
                    bmp._createBaseTexture(fakeImage);
                    var sp = new Sprite();
                    sp._bitmap = bmp;
                    // 复用一个矩形：orig 与 frame 指向同一个对象
                    var rect = new Rectangle(0, 0, 1000, 1000);
                    sp.texture = { orig: rect, frame: rect };
                    sp._frame = { x: 0, y: 0, width: 1000, height: 1000 };
                    sp._refresh();
                    return JSON.stringify({
                        orig: [sp.texture.orig.width, sp.texture.orig.height],
                        shared: sp.texture.orig === sp.texture.frame,
                    });
                })()
            `, 'shared.js');
            let sh = null;
            try { sh = JSON.parse(shared); } catch (e) { sh = null; }
            check(
                '9m2 orig 与 frame 原本共用矩形时，orig 换成独立对象（采样范围不被扩大）',
                sh && sh.shared === false && sh.orig[0] === 1000 && sh.orig[1] === 1000,
                String(shared),
            );
        }

        // --- 9m2b: 越界帧的绘制几何必须跟随「裁剪后的采样区域」 ---
        // MZ 的 _refresh 会把越界帧裁剪到 baseTexture 内（realX/realW 一套 clamp），
        // 原版 texture.orig 因此等于裁剪后的 realW，而不是未裁剪的 ow。
        // 降采样把 8192x1024 缩成 4096x512 后，setFrame(8000,0,1000,100) 只剩
        // 96 纹理像素可采（=192 逻辑像素）；若把 orig 设成 1000，这 192 像素会被
        // 拉伸成 1000，画面变形。
        {
            const env5 = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            env5.runCode(
                'window.PIXI = { BaseTexture: function (src) { this.source = src; this.width = src.width; this.height = src.height; } };\n' +
                'window.Bitmap = function () { this._image = null; };\n' +
                'Bitmap.prototype._createBaseTexture = function (source) { this._baseTexture = new PIXI.BaseTexture(source); this._baseTexture.width = source.width; this._baseTexture.height = source.height; };\n' +
                'window.Rectangle = function (x, y, width, height) { this.x = x; this.y = y; this.width = width; this.height = height; };\n' +
                'window.Sprite = function () { this._bitmap = null; };\n' +
                // 照搬 MZ Sprite._refresh 的 clamp 逻辑
                'Sprite.prototype._refresh = function () {\n' +
                '  var frameX = Math.floor(this._frame.x), frameY = Math.floor(this._frame.y);\n' +
                '  var frameW = Math.floor(this._frame.width), frameH = Math.floor(this._frame.height);\n' +
                '  var bt = this._bitmap ? this._bitmap._baseTexture : null;\n' +
                '  var bW = bt ? bt.width : 0, bH = bt ? bt.height : 0;\n' +
                '  var realX = Math.min(Math.max(frameX,0), bW), realY = Math.min(Math.max(frameY,0), bH);\n' +
                '  var realW = Math.min(Math.max(frameW - realX + frameX, 0), bW - realX);\n' +
                '  var realH = Math.min(Math.max(frameH - realY + frameY, 0), bH - realY);\n' +
                '  var r = new Rectangle(realX, realY, realW, realH);\n' +
                '  this.pivot = { x: frameX - realX, y: frameY - realY };\n' +
                '  this.texture.frame = r;\n' +
                '  if (!this.texture.trim && !this.texture.rotate) this.texture.orig = r;\n' +
                '};',
                'stubs.js',
            );
            env5.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
            const out5 = env5.runCode(`
                (function () {
                    // 8192x1024 → 4096x512（scale = 0.5）
                    var fakeImage = { width: 8192, height: 1024, naturalWidth: 8192, naturalHeight: 1024, complete: true };
                    var bmp = new Bitmap();
                    bmp._image = fakeImage;
                    Object.defineProperty(bmp, "width", { get: function () { return fakeImage.width; } });
                    Object.defineProperty(bmp, "height", { get: function () { return fakeImage.height; } });
                    bmp._createBaseTexture(fakeImage);
                    // 越界帧：x=8000 起，宽 1000（整图只有 8192 宽）
                    var sp = new Sprite();
                    sp._bitmap = bmp;
                    sp.texture = { orig: null, frame: null };
                    sp._frame = { x: 8000, y: 0, width: 1000, height: 100 };
                    sp._refresh();
                    var overflowing = { orig: [sp.texture.orig.width, sp.texture.orig.height],
                                        frame: [sp.texture.frame.width, sp.texture.frame.height] };
                    // 完全在内：应保持 ow/oh 不变
                    var sp2 = new Sprite();
                    sp2._bitmap = bmp;
                    sp2.texture = { orig: null, frame: null };
                    sp2._frame = { x: 0, y: 0, width: 1000, height: 100 };
                    sp2._refresh();
                    var inside = { orig: [sp2.texture.orig.width, sp2.texture.orig.height] };
                    return JSON.stringify({ overflowing: overflowing, inside: inside, scale: bmp._tyranorTextureScale });
                })()
            `, 'clamp.js');
            let c5 = null;
            try { c5 = JSON.parse(out5); } catch (e) { c5 = null; }
            check(
                '9m2b 越界帧的 orig 跟随裁剪后的采样区域（宽 192 = 只剩 192 逻辑像素可采，不是未裁剪的 1000）',
                // 宽度越界被裁到 192；高度 100 整段都在图内（图高 1024），保持不变
                c5 && Math.abs(c5.overflowing.orig[0] - 192) < 1 && Math.abs(c5.overflowing.orig[1] - 100) < 1,
                String(out5),
            );
            check(
                '9m2b 未越界帧保持原显示尺寸（1000×100 不变）',
                c5 && Math.abs(c5.inside.orig[0] - 1000) < 1 && Math.abs(c5.inside.orig[1] - 100) < 1,
                String(out5),
            );
        }

        // --- 9m3: TilingSprite 的默认整图帧不能被折算成 1x1 ---
        {
            const env3 = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            env3.runCode(
                'window.PIXI = { BaseTexture: function (src) { this.source = src; this.width = src.width; this.height = src.height; } };\n' +
                'window.Bitmap = function () { this._image = null; };\n' +
                'Bitmap.prototype._createBaseTexture = function (source) { this._baseTexture = new PIXI.BaseTexture(source); this._baseTexture.width = source.width; this._baseTexture.height = source.height; };\n' +
                'window.TilingSprite = function () { this._bitmap = null; this.sampled = null; };\n' +
                // 仿 MZ：宽高都为 0 时用整张 bitmap
                'TilingSprite.prototype._refresh = function () {\n' +
                '  var f = { x: this._frame.x, y: this._frame.y, width: this._frame.width, height: this._frame.height };\n' +
                '  if (f.width === 0 && f.height === 0 && this._bitmap) { f.width = this._bitmap.width; f.height = this._bitmap.height; }\n' +
                '  this.sampled = [f.width, f.height];\n' +
                '};',
                'stubs.js',
            );
            env3.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
            const out3 = env3.runCode(`
                (function () {
                    var fakeImage = { width: 15400, height: 1000, naturalWidth: 15400, naturalHeight: 1000, complete: true };
                    var bmp = new Bitmap();
                    bmp._image = fakeImage;
                    Object.defineProperty(bmp, "width", { get: function () { return fakeImage.width; } });
                    Object.defineProperty(bmp, "height", { get: function () { return fakeImage.height; } });
                    bmp._createBaseTexture(fakeImage);
                    var ts = new TilingSprite();
                    ts._bitmap = bmp;
                    ts._frame = { x: 0, y: 0, width: 0, height: 0 };  // 默认整图帧
                    ts._refresh();
                    return JSON.stringify({
                        sampled: ts.sampled,
                        texture: [bmp._baseTexture.width, bmp._baseTexture.height],
                        frameAfter: [ts._frame.width, ts._frame.height],
                        coversWhole: ts.sampled[0] >= bmp._baseTexture.width - 1,
                    });
                })()
            `, 'tiling-zero.js');
            let z = null;
            try { z = JSON.parse(out3); } catch (e) { z = null; }
            check(
                '9m3 TilingSprite 默认整图帧换算后仍覆盖整张纹理（不能退化成 1x1）',
                z && z.coversWhole === true,
                String(out3),
            );
            // **零帧必须原样保住**：MZ 换 bitmap 后会再刷新一次、仍靠零帧选整张新图。
            // 若 finally 把展开后的尺寸写回 _frame，零帧永久丢失，换更大的图会只显示一部分。
            check(
                '9m3 零帧在刷新后仍是 0（换 bitmap 时能重新选整张新图）',
                z && z.frameAfter[0] === 0 && z.frameAfter[1] === 0,
                z ? `frame=${z.frameAfter}` : String(out3),
            );

            // 换一张更大的 bitmap 后再刷新：零帧应选出新的整图，而不是沿用旧尺寸
            const swap = env3.runCode(`
                (function () {
                    var big = { width: 16384, height: 2048, naturalWidth: 16384, naturalHeight: 2048, complete: true };
                    var bmp2 = new Bitmap();
                    bmp2._image = big;
                    Object.defineProperty(bmp2, "width", { get: function () { return big.width; } });
                    Object.defineProperty(bmp2, "height", { get: function () { return big.height; } });
                    bmp2._createBaseTexture(big);
                    var ts = new TilingSprite();
                    ts._bitmap = bmp2;
                    ts._frame = { x: 0, y: 0, width: 0, height: 0 };  // 零帧，仍在
                    ts._refresh();
                    return JSON.stringify({
                        sampled: ts.sampled,
                        texture: [bmp2._baseTexture.width, bmp2._baseTexture.height],
                        coversWhole: ts.sampled[0] >= bmp2._baseTexture.width - 1,
                    });
                })()
            `, 'tiling-swap.js');
            let sw = null;
            try { sw = JSON.parse(swap); } catch (e) { sw = null; }
            check(
                '9m3 换更大的 bitmap 后零帧仍选中新整图',
                sw && sw.coversWhole === true,
                String(swap),
            );
        }

        // --- 9m4: 明文回退素材必须能通过 MZ 的解密入口 ---
        // MZ 在 hasEncryptedImages 为真时一律请求 `_` 后缀，_onXhrLoad 对 status<400
        // 无条件调 decryptArrayBuffer；它先校验 RPGMV 头，明文 PNG 必然抛
        // "Decryption error"，图片永远不显示。服务端的明文回退只把明文用 200 返回，
        // 不解这一层就白做。
        {
            const env4 = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
            env4.runCode(
                // 仿 MZ 的 Utils 与加密头校验
                'window.Utils = {\n' +
                '  _encryptionKey: "00112233445566778899aabbccddeeff",\n' +
                '  decryptArrayBuffer: function (source) {\n' +
                '    var h = new Uint8Array(source, 0, 16);\n' +
                '    var hex = Array.from(h, function (x) { return x.toString(16); }).join(",");\n' +
                '    if (hex !== "52,50,47,4d,56,0,0,0,0,3,1,0,0,0,0,0") throw new Error("Decryption error");\n' +
                '    var body = source.slice(16);\n' +
                '    return body;\n' +
                '  }\n' +
                '};',
                'utils.js',
            );
            env4.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
            const out4 = env4.runCode(`
                (function () {
                    // 明文 PNG：前 8 字节是 PNG 魔数
                    var png = new Uint8Array([0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a,0,0,0,13,0,0,0,1,0,0,0,1]);
                    var plainOk = false;
                    try { var r = Utils.decryptArrayBuffer(png.buffer); plainOk = r === png.buffer; } catch (e) {}
                    // 真加密素材：RPGMV 头，应仍走原解密
                    var enc = new Uint8Array(32);
                    var head = [0x52,0x50,0x47,0x4d,0x56,0,0,0,0,3,1,0,0,0,0,0];
                    for (var i = 0; i < 16; i++) enc[i] = head[i];
                    var encOk = false, encErr = null;
                    try { var r2 = Utils.decryptArrayBuffer(enc.buffer); encOk = (r2.byteLength === 16); } catch (e) { encErr = String(e.message); }
                    // 坏数据仍应抛错（不能把损坏素材当明文放行）
                    var bad = new Uint8Array([1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20]);
                    var badThrew = false;
                    try { Utils.decryptArrayBuffer(bad.buffer); } catch (e) { badThrew = true; }
                    return JSON.stringify({ plainOk: plainOk, encOk: encOk, encErr: encErr, badThrew: badThrew });
                })()
            `, 'plain.js');
            let p4 = null;
            try { p4 = JSON.parse(out4); } catch (e) { p4 = null; }
            check(
                '9m4 明文 PNG 直通（不再抛 Decryption error，混合工程的补丁素材能显示）',
                p4 && p4.plainOk === true,
                String(out4),
            );
            check(
                '9m4 真加密素材仍走原解密（RPGMV 头不变）',
                p4 && p4.encOk === true,
                String(out4),
            );
            check(
                '9m4 损坏数据仍抛错（不把非明文当明文放行）',
                p4 && p4.badThrew === true,
                String(out4),
            );
        }
    }

        // --- 9n: 就绪探针的真值表（用真的 JS 引擎执行探针本身） ---
        // 之前探针只判 SceneManager._scene，会在「场景刚 new 出来、数据库一个字节都没加载」
        // 时就判就绪——真机表现是黑屏（日志 11_28-19-34-33_667.log：mz scene ready
        // after 700ms 之后一个 data 请求都没有）。
        //
        // 同时守住两个**字段名**事实（实测 rmmz_core v1.1.0）：
        //   - MZ 的渲染器是 Graphics._app，没有 _renderer（那是 MV/PIXI4 的字段）；
        //   - Graphics.frameCount 只置 0、从不递增，不能作「主循环已跑帧」的判据。
        // 用错任何一个都会让探针恒 false → 每次启动都拖到 15s 超时。
        {
            const probeSrc = fs.readFileSync(
                path.join(__dirname, '..', '..', 'main', 'java', 'com', 'core', 'rpgmaker', 'RpgMakerStartupGate.kt'),
                'utf8',
            );
            const m = probeSrc.match(/READY_PROBE_JS\s*=\s*((?:"[^"]*"\s*\+?\s*)+)/);
            if (!m) {
                check('9n 能从 Kotlin 源码中取出 READY_PROBE_JS', false, '未匹配到定义');
            } else {
                const jsProbe = m[1].split('\n')
                    .map((line) => line.trim())
                    .filter((line) => line.startsWith('"'))
                    .map((line) => line.replace(/^"/, '').replace(/"\s*\+?\s*$/, ''))
                    .join('');
                const runProbe = (setupJs) => {
                    const shim = { frameCount: 0 };
                    shim.window = shim;
                    shim.globalThis = shim;
                    const ctx = vm.createContext(shim);
                    try {
                        vm.runInContext(setupJs, ctx, { filename: 'ready-setup.js' });
                        return vm.runInContext(jsProbe, ctx, { filename: 'ready-probe.js' });
                    } catch (e) {
                        return 'threw:' + e.message;
                    }
                };
                const cases = [
                    ['只有 _scene 不够', 'window.SceneManager={_scene:{}};', false],
                    ['数据库未加载不够', 'window.SceneManager={_scene:{}};window.DataManager={isDatabaseLoaded:function(){return false}};window.Graphics={_app:{}};', false],
                    ['渲染器未建不够', 'window.SceneManager={_scene:{}};window.DataManager={isDatabaseLoaded:function(){return true}};window.Graphics={};', false],
                    ['MZ 真实形状（_app）才就绪', 'window.SceneManager={_scene:{}};window.DataManager={isDatabaseLoaded:function(){return true}};window.Graphics={_app:{}};', true],
                    ['MV 的 _renderer 也兼容', 'window.SceneManager={_scene:{}};window.DataManager={isDatabaseLoaded:function(){return true}};window.Graphics={_renderer:{}};', true],
                    ['只有 frameCount 不算就绪', 'window.SceneManager={_scene:{}};window.DataManager={isDatabaseLoaded:function(){return true}};window.Graphics={frameCount:99};', false],
                ];
                for (const [label, setup, expected] of cases) {
                    const got = runProbe(setup);
                    check('9n ' + label, got === expected, '期望 ' + expected + '，实际 ' + String(got));
                }
                check(
                    '9n 探针不得依赖 frameCount（MZ 里它从不递增）',
                    !jsProbe.includes('frameCount'),
                    jsProbe,
                );
            }
        }

        // --- 9g: managers hook 的存档桥往返 + _stretchHeight 铺满 ---
        const saves = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
        saves.runCode(
            'window.Graphics = { _stretchHeight: function () { return document.documentElement.clientHeight * 0.9; } };\n' +
            'window.SceneManager = {};',
            'rmmz_core.js',
        );
        saves.runCode(MZ_V2_CORE_HOOK_CODE, '__mz_core_hook.js');
        check(
            '9g Graphics._stretchHeight 铺满（不留 0.9 的黑边）',
            saves.sandbox.Graphics._stretchHeight() === 720,
            String(saves.sandbox.Graphics._stretchHeight()),
        );
        saves.runCode(MZ_V2_MANAGERS_HOOK_CODE, '__mz_managers_hook.js');
        await saves.sandbox.StorageManager.saveObject('global', { version: 1, title: 'MZ v2 Save' });
        const loadedV2 = await saves.sandbox.StorageManager.loadObject('global');
        check(
            '9g MZ v2 存档桥往返正常（引擎侧仍存明文 JSON）',
            saves.sandbox.StorageManager.exists('global') === true &&
                loadedV2 && loadedV2.title === 'MZ v2 Save' &&
                saves.sandbox.SceneManager.isGameActive() === true,
        );

        // 写盘失败时 saveObject 必须 reject，不能以 false 兑现：
        // MZ 把「兑现」当保存成功，玩家会看到保存完成而磁盘上还是旧档。
        const failing = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
        failing.runCode(MZ_V2_MANAGERS_HOOK_CODE, '__mz_managers_hook.js');
        failing.sandbox.saveDataManager.Save = function () { return false; };
        let rejected = false;
        try {
            await failing.sandbox.StorageManager.saveObject('global', { version: 1 });
        } catch (e) {
            rejected = /write failed/i.test(String(e && e.message));
        }
        check('9g 写盘失败时 saveObject 拒绝 Promise（不把失败当成功）', rejected === true);

        // 成功路径的兑现值保持原样（桥返回 true 时仍是 true）
        const okEnv = makeMzV2Env({ engine: 'MZ', version: 'v2', effekseer: true, audioStreaming: true });
        okEnv.runCode(MZ_V2_MANAGERS_HOOK_CODE, '__mz_managers_hook.js');
        const okResult = await okEnv.sandbox.StorageManager.saveObject('global', { version: 1 });
        check('9g 写盘成功时兑现值保持 true', okResult === true);
    }
}

/** 与 RpgEffekseerGate.effekseerStubScript() 同源的桩脚本（去掉 <script> 包裹）。 */
function RpgEffekseerGateStubSource() {
    return `
        (function () {
          var cfg = window.__tyranorRpg;
          if (!cfg || cfg.effekseer !== false) return;
          var silent = {
            initRuntime: function (url, onLoad) {
              if (typeof onLoad === "function") onLoad();
            },
            createContext: function () { return null; }
          };
          try {
            Object.defineProperty(window, "effekseer", {
              configurable: true,
              get: function () { return silent; },
              set: function () {}
            });
          } catch (e) {}
        })();
    `;
}


runTests()
    .then(() => {
        console.log(failed === 0 ? '\nSemua skenario lulus.' : '\nGagal ' + failed + ' skenario.');
        process.exit(failed === 0 ? 0 : 1);
    })
    .catch((err) => {
        console.error('Harness error:', err);
        process.exit(1);
    });
