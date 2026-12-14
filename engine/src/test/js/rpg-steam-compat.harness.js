// RPG Maker MV/MZ「Steam 客户端兼容」层的回归 harness。
//
// 被测资产：`engine/src/main/assets/rpgmaker/__steam_compat.js`
// 依赖的真实资产：`engine/src/main/assets/rpgmaker/__nwjs_polyfill.js`（提供 require / process，
// 以及每 100ms 把 Utils.isNwjs 钉回 false 的 pin——正是本层要与之共存的既有语义）。
//
// 一个容易搞错的时序（本文件按真实顺序复现）：会话配置（`window.__tyranorSteam`）与本层
// 都在 `</head>` 注入、**早于**游戏核心；而 `Utils` / `StorageManager` 由核心脚本定义，
// 所以本层先在原地试一次，再靠轮询把握手方法换成访问器。harness 因此按
// 「垫片 → 会话配置 + 兼容层 → 核心 → 插件 → load」的顺序求值（第 13 节另测核心在前）。
//
// 覆盖：
//   1 前置：开关关闭（不注入本层）时，Steam 门槛仍为 false —— 关闭态基线（与既有垫片一致）
//   2 求值期：Utils.isNwjs() 为 true、StorageManager.isLocalMode() 恒为 false、轮询周期
//   3 替身模块：getAppId/语言/成就/DLC/云存档，未建模 API 的 typeof 与 in 一致且回调不丢
//   4 require 别名：JoiPlay 四别名 + 相对写法命中；`./lib/greenworks-win64` 与 resolve 语义
//   5 与垫片争用：非严格/严格模式再赋值都不改变本会话语义
//   6 load 之后：isNwjs 回到 false，存档分支仍是 Web 存档，替身仍可用
//   7 幂等：重复求值不叠包装
//   8 没有可拦截的 require 时只告警，不抛错
//   9 时序：pin 之前 / pin 之后求值插件都不产生新的崩溃路径
//  10 兜底与清理：60s 放弃轮询、pagehide 清定时器
//  11 MZ 形态：同样的门控与恢复点
//  12 isNwjs 不可重定义：退回「赋值 + 每 tick 重申」，不停在半启用
//  13 核心先于本层：同步生效，不等轮询
//  14 就绪标记与告警：require 不可用不置标记；求值期未门控时 load 留 warn
//  4b `require.resolve` 的委托：greenworks 返回请求名，其余落到原实现（含 MODULE_NOT_FOUND）
//  15 没有真 fs：不广播桌面环境（fs 只是空桩）；只认 `__tyranorFsState.real`、伪造的
//     函数形态桥与「桥在但无标记」都不算数
//  15b 标记写了非 true：即便桥对象还在也不广播
//  15c `__tyranorFsState` 的 getter 抛错：不门控、不抛错、留 warn
//  16 isLocalMode 不可固定（不可重定义且不可写 / 空 setter 访问器）：fail-closed 停止维持，
//     且不留 8ms 轮询（16b 后续 tick 才失败、16c 空 setter、16d 整对象替换、
//     16e 赋值不可改写、16f getter 抛错、16g 同对象重定义不得调用游戏 setter（本层 abort
//     不写被钉对象）、16h 兜底赋值被吞时留「无法收口」warn 且不静默早退、
//     16i frozen 替换后收口失败（轮询到 60s 才清）、16j 兜底赋值成功路径不得误报、
//     16k 替换后又换回原对象按身份跳过写入）
//  17 已知边界：求值期被捕获的 isNwjs 函数/返回值不可回收（钉住当前行为）
//  18 语言映射（zh 简繁 / ja / ko / 空 language 回退 / 无 navigator.language）
//  19 MZ 会话：插件成功路径、恢复点、无真 fs（MZ corescript 未入库，桩与 MV 同形，
//     不代表真实 MZ 核心行为）
//
// 已知的夹具边界：
//   - 本 harness 只加载 base 垫片（不加载 v1/v2 资产）：生产里 v2 的 makeRequire 会给被
//     加载模块传它自己的 require，那条「模块内部 require」的路径不在断言范围内；greenworks
//     插件都从脚本作用域取全局 `require`，故影响有限。
//   - MZ 侧与 JVM 侧只验证「宿主把 v2 会话判成 v2 并注入」这一层，MZ 核心本身未 vendored。
//
// 说明：插件侧的夹具按 OrangeGreenworks.js v1.2 的分支结构重写（默认桩 `isSubscribedApp`
// 恒 false；只有 `Utils.isNwjs()` 为真且 `require('./greenworks')` 拿到模块、`initAPI()`
// 返回真时，才把默认桩替换成读 greenworks 的实现；末尾仍把 `Hudell.OrangeGreenworks`
// 赋给全局）。商业插件原文不入库，因此这里断言的是「宿主提供的环境能否让那条分支走到
// true」，不代表该插件在真机上的完整兼容性（真机与商业样本未验证）。
//
// 运行：node rpg-steam-compat.harness.js（或 ./gradlew :engine:jsSteamCompatHarness）
'use strict';

const nodeRequire = require;
const fs = nodeRequire('fs');
const path = nodeRequire('path');
const vm = nodeRequire('vm');

const ASSETS = path.resolve(__dirname, '..', '..', 'main', 'assets');
const POLYFILL = path.join(ASSETS, 'rpgmaker', '__nwjs_polyfill.js');
const STEAM_COMPAT = path.join(ASSETS, 'rpgmaker', '__steam_compat.js');

const POLYFILL_CODE = fs.readFileSync(POLYFILL, 'utf8');
const STEAM_COMPAT_CODE = fs.readFileSync(STEAM_COMPAT, 'utf8');

let failed = 0;
let total = 0;
function check(name, cond, detail) {
    total++;
    if (cond && typeof cond.then === 'function') {
        failed++;
        console.log('  FAIL  ' + name + '  -> 断言值是 Promise（恒真）；请 await 后传布尔值');
        return;
    }
    if (cond) {
        console.log('  ok    ' + name);
        return;
    }
    failed++;
    let extra = '';
    if (typeof detail === 'function') {
        try { extra = '  -> ' + JSON.stringify(detail()); } catch (e) { extra = '  -> <求值抛出 ' + e.message + '>'; }
    }
    console.log('  FAIL  ' + name + extra);
}

/** 执行一段会抛错的探针：返回 true 或错误文本（供「不得抛错」类断言复用）。 */
function noThrow(fn) {
    try {
        fn();
        return true;
    } catch (e) {
        return String((e && e.message) || e);
    }
}

// MV 1.6.1 核心的最小形态：`Utils` / `StorageManager` 是**函数对象**（不是 `var X = {}`），
// 这正是「不能用 window 属性拦截」的原因，也是本 harness 要守住的前提。
const CORE_STUB = `
function Utils() { throw new Error('This is a static class'); }
Utils.RPGMAKER_NAME = 'MV';
Utils.RPGMAKER_VERSION = '1.6.1';
Utils.isMobileDevice = function () { return true; };
Utils.isNwjs = function () { return typeof require === 'function' && typeof process === 'object'; };
function StorageManager() { throw new Error('This is a static class'); }
StorageManager.isLocalMode = function () { return Utils.isNwjs(); };
StorageManager.saveToLocalFile = function () { window.__localSaves = (window.__localSaves || 0) + 1; };
StorageManager.saveToWebStorage = function (id, json) {
    window.__webSaves = window.__webSaves || {};
    window.__webSaves[id] = json;
    return true;
};
function DataManager() { throw new Error('This is a static class'); }
DataManager.saveBranch = function () { return StorageManager.isLocalMode() ? 'local' : 'web'; };
`;

// 按 OrangeGreenworks.js v1.2 的分支结构重写的夹具：
// 只有 `Utils.isNwjs()` 为真、且 `require('./greenworks')` 拿到模块并 initAPI 成功，
// `isSubscribedApp` 才会从「默认桩 false」被替换掉。
const PLUGIN_STUB = `
var Hudell = { OrangeGreenworks: {} };
(function ($) {
    $.isSubscribedApp = function (appId) { return false; };
    $.isSteamRunning = function () { return false; };
    if (Utils.isNwjs()) {
        $.initialized = false;
        try {
            $.greenworks = require('./greenworks');
        } catch (e) {
            $.greenworks = false;
            $.loadError = String((e && e.message) || e);
        }
        if ($.greenworks) {
            $.initialized = $.greenworks.initAPI();
            if (!$.initialized) return;
            $.steamId = $.greenworks.getSteamId();
            $.isSteamRunning = function () { return $.greenworks.isSteamRunning(); };
            $.isSubscribedApp = function (appId) { return $.greenworks.isSubscribedApp(appId); };
            $.getGameLanguage = function () { return $.greenworks.getCurrentGameLanguage(); };
        }
    }
})(Hudell.OrangeGreenworks);
window.OrangeGreenworks = Hudell.OrangeGreenworks;
`;

// MZ 的核心形态：`Utils` / `StorageManager` 同样是函数对象，`isLocalMode` 同样委托
// `isNwjs`（MV 与 MZ 在这一点上没有差别，MZ 只是文件名与版本号不同）。
const CORE_STUB_MZ = CORE_STUB
    .replace("Utils.RPGMAKER_NAME = 'MV';", "Utils.RPGMAKER_NAME = 'MZ';")
    .replace("Utils.RPGMAKER_VERSION = '1.6.1';", "Utils.RPGMAKER_VERSION = '1.9.0';");

function makeEnv(options) {
    const intervals = new Map(); // id -> { fn, ms }
    const timeouts = new Map(); // id -> { fn, ms }
    const registered = []; // 曾经注册过的 interval 周期（含已自清的），用来断言「本层确实用了短周期」
    const listeners = {};
    let nextId = 1;

    const warnings = [];
    const sandbox = {
        console: {
            log() {}, error() {}, info() {}, debug() {},
            warn: (message) => { warnings.push(String(message)); },
        },
        // 记录延迟而不是丢掉：本层靠「轮询周期远小于垫片的 100ms pin」成立，
        // 周期被改大在行为上等价于开关失灵，必须能被断言发现。
        setInterval: (fn, ms) => {
            const id = nextId++;
            registered.push(ms);
            intervals.set(id, { fn, ms });
            return id;
        },
        clearInterval: (id) => { intervals.delete(id); },
        setTimeout: (fn, ms) => { const id = nextId++; timeouts.set(id, { fn, ms }); return id; },
        clearTimeout: (id) => { timeouts.delete(id); },
        addEventListener: (type, fn) => { (listeners[type] = listeners[type] || []).push(fn); },
        removeEventListener: () => {},
        dispatchEvent: () => true,
    };
    const element = () => ({
        style: {}, parentNode: { style: {} },
        appendChild() {}, removeChild() {}, setAttribute() {},
        addEventListener() {}, removeEventListener() {},
        getContext: () => null,
    });
    sandbox.document = {
        body: element(), head: element(), documentElement: { style: {}, clientHeight: 720, clientWidth: 1280 },
        createElement: element, getElementById: () => null,
        addEventListener: sandbox.addEventListener, removeEventListener: sandbox.removeEventListener,
        fullscreenElement: null, webkitFullscreenElement: null,
    };
    const navigatorLanguage = options && Object.prototype.hasOwnProperty.call(options, 'navigatorLanguage')
        ? options.navigatorLanguage
        : 'zh-CN';
    sandbox.navigator = {
        userAgent: 'Mozilla/5.0 (Linux; Android 13) Chrome/124.0.0.0 Mobile',
        language: navigatorLanguage,
    };
    if (options && options.navigatorLanguages) sandbox.navigator.languages = options.navigatorLanguages;
    // v2 会话的宿主角：`__nwjs_polyfill_v2.js` 只有看到它才把 fs 接到真实现。
    // 本 harness 不加载 v2 垫片，但门控前提只认这个能力标记（`__tyranorFsState.real`），
    // 桥对象存在性不参与判断；标记缺失/非 true/伪造桥三种形态都要覆盖。
    if (options && options.realFs === false) {
        delete sandbox.TyranorFs;
        delete sandbox.__tyranorFsState;
    } else if (options && options.bridgeOnly) {
        // 桥在、但 v2 段没写标记（中途异常）：fs 仍是空桩，不能门控。
        sandbox.TyranorFs = { readFile: () => null, writeFile: () => true };
        delete sandbox.__tyranorFsState;
    } else if (options && options.fsMarkerOnly) {
        delete sandbox.TyranorFs;
        sandbox.__tyranorFsState = { baseDir: '/sdcard/game', dataDir: '/sdcard/game/AppData', real: true };
    } else if (options && options.fsMarkerFalse) {
        // v2 标记写了非 true：说明 fs 没接上，即便桥对象还在也不能广播桌面环境。
        sandbox.TyranorFs = { readFile: () => null, writeFile: () => true };
        sandbox.__tyranorFsState = { baseDir: '', dataDir: '', real: false };
    } else if (options && options.forgedBridge) {
        sandbox.TyranorFs = function forgedBridge() {};
        delete sandbox.__tyranorFsState;
    } else {
        // 生产 v2 形态：宿主注册桥，v2 垫片接上真 fs 后写标记；门控只认标记。
        sandbox.TyranorFs = { readFile: () => null, writeFile: () => true };
        sandbox.__tyranorFsState = { baseDir: '/sdcard/game', dataDir: '/sdcard/game/AppData', real: true };
    }
    sandbox.location = { href: 'http://127.0.0.1:8080/index.html', reload() {} };
    const webStorage = new Map();
    sandbox.localStorage = {
        getItem: (k) => (webStorage.has(String(k)) ? webStorage.get(String(k)) : null),
        setItem: (k, v) => { webStorage.set(String(k), String(v)); },
        removeItem: (k) => { webStorage.delete(String(k)); },
    };
    sandbox.window = sandbox;
    sandbox.self = sandbox;
    sandbox.global = sandbox;
    sandbox.globalThis = sandbox;
    sandbox.window.open = () => null;

    const context = vm.createContext(sandbox);
    const run = (code, filename) => vm.runInContext(code, context, { filename });

    return {
        sandbox,
        run,
        // 推进所有仍在运行的 interval 一次：垫片的 100ms pin 与本层的 8ms pin 都会跑到
        flushIntervals() {
            for (const [id, rec] of [...intervals.entries()]) {
                if (!intervals.has(id)) continue;
                try { rec.fn(); } catch (e) { throw new Error('interval 抛出：' + ((e && e.message) || e)); }
            }
        },
        // 兜底定时器（60s 放弃轮询）与 pagehide 清理不能只靠读代码：这里把它们触发一次
        flushTimeouts() {
            const pending = [...timeouts.values()];
            timeouts.clear();
            for (const rec of pending) {
                try { rec.fn(); } catch (e) { throw new Error('timeout 抛出：' + ((e && e.message) || e)); }
            }
        },
        liveIntervals: () => intervals.size,
        liveDelays: () => [...intervals.values()].map((rec) => rec.ms),
        timeoutDelays: () => [...timeouts.values()].map((rec) => rec.ms),
        registeredDelays: () => registered.slice(),
        warnings: () => warnings.slice(),
        fire(type) {
            for (const fn of (listeners[type] || [])) {
                try { fn(); } catch (e) { throw new Error(type + ' 监听抛出：' + ((e && e.message) || e)); }
            }
        },
        hasListener: (type) => (listeners[type] || []).length > 0,
        listenerCount: (type) => (listeners[type] || []).length,
    };
}

/**
 * 真实顺序：垫片（`</head>`）→ 会话配置（`window.__tyranorSteam`，`</head>`，开关打开才有）
 * → 兼容层脚本（`</head>`）→ 游戏核心（body）→ 插件（`PluginManager` 动态插入）。
 *
 * 注意本 harness 只加载 base 垫片，不加载 `_v1`/`_v2`：v2 的 `require` 对路径型缺失会抛
 * `MODULE_NOT_FOUND`（见 `v2-fs-bridge.harness.js`），本文件关心的是「本层把 greenworks
 * 请求接走之后」的行为，所以用 base 的 `require`（未命中返回 `{}`）即可。
 */
function bootSession(options) {
    const opts = options || {};
    const env = makeEnv(opts);
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    if (opts.steamCompat !== false) {
        env.run("window.__tyranorSteam={appId:'2961460'};", 'session-config');
        env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    }
    env.run(opts.core === 'mz' ? CORE_STUB_MZ : CORE_STUB, opts.core === 'mz' ? 'rmmz_core.js' : 'rpg_core.js');
    if (opts.flush !== false) env.flushIntervals();
    if (opts.withPlugin !== false) env.run(PLUGIN_STUB, 'js/plugins/OrangeGreenworks.js');
    return env;
}

// ---------------------------------------------------------------------------
// 1. 前置：开关关闭时不注入本层，Steam 门槛仍是 false（关闭态基线：与既有垫片一致）
// ---------------------------------------------------------------------------
console.log('\n==== 1 前置：开关关闭（不注入兼容层）====');
{
    const env = bootSession({ steamCompat: false });
    check('1 未注入本层时垫片把 Utils.isNwjs 钉为 false', env.sandbox.Utils.isNwjs() === false,
        () => env.sandbox.Utils.isNwjs());
    check('1 未注入本层时 isLocalMode 也为 false（Web 存档）',
        env.sandbox.StorageManager.isLocalMode() === false);
    const og = env.sandbox.OrangeGreenworks;
    check('1 前置：插件保留默认桩，isSubscribedApp 返回 false',
        og.isSubscribedApp(2961460) === false, () => og.isSubscribedApp(2961460));
    check('1 前置：插件没有拿到 greenworks（$.greenworks 未赋值）',
        og.greenworks === undefined, () => og.greenworks);
    check('1 存档分支为 Web 存档', env.sandbox.DataManager.saveBranch() === 'web');
    check('1 本层未注入时不存在标记', env.sandbox.__tyranorSteamCompat === undefined);
}

// ---------------------------------------------------------------------------
// 2. 打开开关：Boot 阶段 isNwjs=true、isLocalMode 恒 false
// ---------------------------------------------------------------------------
console.log('\n==== 2 Boot 阶段的门控 ====');
const boot = bootSession({ withPlugin: false });
check('2 Boot 阶段 Utils.isNwjs() 为 true', boot.sandbox.Utils.isNwjs() === true,
    () => boot.sandbox.Utils.isNwjs());
check('2 Boot 阶段 Utils.isNwjs 仍是函数（核心/插件按函数调用）',
    typeof boot.sandbox.Utils.isNwjs === 'function');
check('2 Boot 阶段 StorageManager.isLocalMode() 仍为 false（不切换到文件存档）',
    boot.sandbox.StorageManager.isLocalMode() === false,
    () => boot.sandbox.StorageManager.isLocalMode());
check('2 存档分支仍为 Web 存档', boot.sandbox.DataManager.saveBranch() === 'web');
check('2 已注册 load 监听（恢复点）', boot.hasListener('load'));
// 整层的成立条件就是这条：本层轮询必须显著快于垫片 100ms 的 pin，否则插件求值时
// isNwjs 已被钉回 false，开关在行为上等于失灵（且没有任何异常）。
// 用「注册过的周期」而不是活着的定时器：pin 完成后本层会自清，活着的只剩垫片的。
check('2 本层轮询周期显著快于垫片的 100ms pin',
    boot.registeredDelays().some((ms) => typeof ms === 'number' && ms <= 20),
    () => boot.registeredDelays());
check('2 垫片的 100ms pin 仍在（本层没有把它替换掉）',
    boot.registeredDelays().some((ms) => ms >= 100), () => boot.registeredDelays());

// ---------------------------------------------------------------------------
// 3. 替身模块的接口面
// ---------------------------------------------------------------------------
console.log('\n==== 3 greenworks 替身模块 ====');
{
    const env = bootSession({ withPlugin: true });
    const og = env.sandbox.OrangeGreenworks;
    const greenworks = og.greenworks;
    check('3 插件分支进入成功路径（Load 前 isNwjs 为 true）', og.initialized === true,
        () => ({ initialized: og.initialized, loadError: og.loadError }));
    check('3 initAPI() 返回 true', greenworks && greenworks.initAPI() === true);
    check('3 getSteamId().screenName 可用于日志/展示',
        !!(greenworks && greenworks.getSteamId() && typeof greenworks.getSteamId().screenName === 'string'),
        () => (greenworks && greenworks.getSteamId()));
    check('3 getAppId() 取会话配置里的 App ID', greenworks.getAppId() === 2961460,
        () => greenworks.getAppId());
    check('3 isSteamRunning() 为 true', greenworks.isSteamRunning() === true);
    check('3 isSubscribedApp(2961460) 为 true（本作的门槛）',
        greenworks.isSubscribedApp(2961460) === true);
    check('3 isSubscribedApp 对其他 App ID 同样放行（与 JoiPlay 替身同语义）',
        greenworks.isSubscribedApp(480) === true);
    check('3 插件侧 isSubscribedApp 已被替换成「恒真」实现',
        og.isSubscribedApp(2961460) === true);
    check('3 未建模 API 退化成不抛错的桩', typeof greenworks.ugcGetItems === 'function' &&
        Array.isArray(greenworks.ugcGetItems()));
    check('3 完全未知的 API 也是函数且调用返回 null（不 TypeError）',
        typeof greenworks.someFutureApi === 'function' && greenworks.someFutureApi(1, 2) === null);
    // `get` 给桩、`has` 也必须一致，否则「先探测再调用」的插件会走进「不支持」分支。
    check('3 存在性探测与取值一致（in 与 typeof 不矛盾）',
        ('someFutureApi' in greenworks) === true,
        () => ['someFutureApi' in greenworks, typeof greenworks.someFutureApi]);
    check('3 未建模 API 的末位回调会被调用一次（不卡死 boot）', (() => {
        let got = 'unset';
        greenworks.someCallbackApi(1, 2, (value) => { got = value; });
        return got === null;
    })());
    check('3 不是 thenable（避免 await / Promise.resolve 卡住）', typeof greenworks.then === 'undefined');
    check('3 then 在 in 探测里同样不可见', ('then' in greenworks) === false);
    check('3 FriendFlags 枚举存在（插件直接读 .Immediate）',
        typeof greenworks.FriendFlags.Immediate === 'number');
    // 语言按宿主 UI 语言（navigator.language = zh-CN）回报，而不是固定 english：
    // 按 getGameLanguage() 切资源/字体的作品在中文机上才不会被带到英文分支。
    check('3 语言取宿主 UI 语言（zh-CN → schinese）',
        greenworks.getCurrentGameLanguage() === 'schinese' &&
        greenworks.getCurrentUILanguage() === 'schinese',
        () => [greenworks.getCurrentUILanguage(), greenworks.getCurrentGameLanguage()]);
    check('3 插件的 getGameLanguage 走替身（不是固定值）',
        typeof og.getGameLanguage === 'function' && og.getGameLanguage() === 'schinese');
    // DLC 按「没有附带 DLC 资源」处理：所有权门槛是 isSubscribedApp，谎称安装会让作品
    // 去读并不存在的 DLC 文件（v2 的 fs 是真的）。
    check('3 DLC 不谎称已安装（避免读不存在的 DLC 资源）',
        greenworks.isDLCInstalled(123) === false && greenworks.getDLCCount() === 0);
    check('3 云存档声明为未启用（不把游戏引到云端清理分支）',
        greenworks.isCloudEnabled() === false && greenworks.isCloudEnabledForUser() === false);
    // 没有 Steam 云：文件接口必须如实返回失败。伪造「写成功」会让插件跳过自己的
    // 存档回退，重开游戏就丢数据。
    check('3 云文件读取为 null（按「云端无存档」回落）',
        greenworks.fileRead('x') === null && greenworks.fileExists('x') === false);
    check('3 云文件写入如实返回失败（不 ack 一个没落盘的写入）', (() => {
        let ack = 'unset';
        const returned = greenworks.fileWrite('a.sav', 'x', 1, (ok) => { ack = ok; });
        return returned === false && ack === false;
    })());
    check('3 云文件删除同样返回失败', (() => {
        let ack = 'unset';
        const returned = greenworks.fileDelete('a.sav', (ok) => { ack = ok; });
        return returned === false && ack === false;
    })());
    check('3 成就接口回调不抛错', (() => {
        let called = 0;
        greenworks.activateAchievement('ACH', () => { called++; });
        greenworks.getAchievement('ACH', () => { called++; });
        return called === 2;
    })());
}

// ---------------------------------------------------------------------------
// 4. require 别名
// ---------------------------------------------------------------------------
console.log('\n==== 4 require 别名 ====');
{
    const env = bootSession({ withPlugin: false });
    const greenworks = env.sandbox.require('greenworks');
    const aliases = [
        'greenworks', './greenworks', '../greenworks', 'greenworks.js', './greenworks.js',
        './greenworks/greenworks', 'js/libs/greenworks', './js/libs/greenworks',
        './lib/greenworks', 'lib/greenworks', 'greenworks\\greenworks.js',
    ];
    const missed = aliases.filter((name) => env.sandbox.require(name) !== greenworks);
    check('4 JoiPlay 四别名与常见相对写法全部命中同一模块', missed.length === 0, () => missed);
    check('4 原生绑定名不被替换（./lib/greenworks-win64 仍走原实现）',
        env.sandbox.require('./lib/greenworks-win64') !== greenworks,
        () => Object.keys(env.sandbox.require('./lib/greenworks-win64')));
    check('4 无关模块不受影响（比 unshift 只多一层包装）',
        env.sandbox.require('nw.gui') !== greenworks && typeof env.sandbox.require('fs') === 'object');
    check('4 原 require 上的扩展属性被保留', typeof env.sandbox.require.resolve === 'function');
    // 用 require.resolve 做能力探测的插件不能拿到 MODULE_NOT_FOUND（与调用侧相反）。
    check('4 require.resolve 对 greenworks 返回请求名且不抛错',
        env.sandbox.require.resolve('./greenworks') === './greenworks',
        () => noThrow(() => env.sandbox.require.resolve('./greenworks')));
}

// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// 4b. `require.resolve` 的委托：非 greenworks 请求必须落到原实现
// ---------------------------------------------------------------------------
console.log('\n==== 4b require.resolve 委托 ====');
{
    const env = makeEnv();
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    // 模仿 v2 的 resolve：未知名抛 MODULE_NOT_FOUND（base 垫片自己那个是恒等函数，测不出委托）
    env.run(`
        window.__resolveSeen = [];
        window.require.resolve = function (name) {
            window.__resolveSeen.push(name);
            if (name === 'fs') return '/REAL/fs';
            throw new Error('MODULE_NOT_FOUND: ' + name);
        };
    `, 'stub-require-resolve');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    check('4b require.resolve 对非 greenworks 请求委托原实现',
        env.sandbox.require.resolve('fs') === '/REAL/fs',
        () => env.sandbox.require.resolve('fs'));
    check('4b 委托时原 resolve 被调用一次',
        env.sandbox.__resolveSeen.join(',') === 'fs', () => env.sandbox.__resolveSeen);
    check('4b greenworks 请求不进入原 resolve',
        env.sandbox.require.resolve('./greenworks') === './greenworks' &&
        env.sandbox.__resolveSeen.indexOf('./greenworks') < 0,
        () => env.sandbox.__resolveSeen);
    check('4b 未知模块的 MODULE_NOT_FOUND 仍由原 resolve 抛出（不吞错）',
        noThrow(() => env.sandbox.require.resolve('not-a-module')) !== true,
        () => noThrow(() => env.sandbox.require.resolve('not-a-module')));
}

// ---------------------------------------------------------------------------
// 15c. `__tyranorFsState` 的 getter 抛错：不门控、不抛错、留 warn
// ---------------------------------------------------------------------------
console.log('\n==== 15c 标记读取抛错 ====');
{
    const env = makeEnv();
    env.run("Object.defineProperty(window, '__tyranorFsState', { configurable: true, get: function () { throw new Error('boom'); } });", 'broken-marker');
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    let threw = null;
    try { env.run(STEAM_COMPAT_CODE, '__steam_compat.js'); } catch (e) { threw = e; }
    check('15c 标记 getter 抛错时求值不抛错', threw === null,
        () => (threw ? String(threw.message || threw) : null));
    env.run(CORE_STUB, 'rpg_core.js');
    env.flushIntervals();
    check('15c 不广播桌面环境（isNwjs 保持 false）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('15c 留下真 fs 相关的 warn',
        env.warnings().some((m) => m.indexOf('真 fs 未就绪') >= 0), () => env.warnings());
    check('15c require 替身仍可用',
        env.sandbox.require('./greenworks').isSubscribedApp(2961460) === true);
}

// 5. 与垫片/插件的再赋值争用
// ---------------------------------------------------------------------------
console.log('\n==== 5 与垫片争用 ====');
{
    const env = bootSession({ withPlugin: false });
    // 垫片 pinIsNwjs 每 100ms 会做一次这样的赋值；插件也可能自行改写。
    env.run('Utils.isNwjs = function () { return false; };', 'pin-overwrite');
    env.run('StorageManager.isLocalMode = function () { return true; };', 'pin-overwrite-local-mode');
    check('5 再赋值后 Boot 阶段仍回答 true（会话语义由 host 会话决定）',
        env.sandbox.Utils.isNwjs() === true, () => env.sandbox.Utils.isNwjs());
    check('5 再赋值后 isLocalMode 仍为 false（存档模式不被插件改写）',
        env.sandbox.StorageManager.isLocalMode() === false,
        () => env.sandbox.StorageManager.isLocalMode());
    env.flushIntervals();
    check('5 垫片 tick 之后语义不变', env.sandbox.Utils.isNwjs() === true &&
        env.sandbox.StorageManager.isLocalMode() === false);
    // 真实垫片是 "use strict"（__nwjs_polyfill.js 首行），它在严格模式下对 Utils.isNwjs
    // 赋值；访问器的空 setter 是唯一挡板——删掉它，这里会抛 TypeError 并中断插件初始化。
    // 非严格模式测不出这一点，所以专列一条。
    check('5 严格模式下再赋值不抛错（空 setter 是唯一挡板）',
        noThrow(() => env.run('(function () { "use strict"; Utils.isNwjs = function () { return false; }; })()', 'strict-overwrite')) === true,
        () => noThrow(() => env.run('(function () { "use strict"; Utils.isNwjs = function () { return false; }; })()', 'strict-overwrite')));
    check('5 严格模式改写后语义不变', env.sandbox.Utils.isNwjs() === true &&
        env.sandbox.StorageManager.isLocalMode() === false);
    check('5 严格模式改写 isLocalMode 不抛错且仍为 false',
        noThrow(() => env.run('(function () { "use strict"; StorageManager.isLocalMode = function () { return true; }; })()', 'strict-local')) === true &&
        env.sandbox.StorageManager.isLocalMode() === false);
}

// ---------------------------------------------------------------------------
// 6. load 之后：回到 false，替身仍在
// ---------------------------------------------------------------------------
console.log('\n==== 6 load 之后 ====');
{
    const env = bootSession({ withPlugin: true });
    const greenworks = env.sandbox.OrangeGreenworks.greenworks;
    env.fire('load');
    check('6 load 后 Utils.isNwjs() 回到 false', env.sandbox.Utils.isNwjs() === false,
        () => env.sandbox.Utils.isNwjs());
    check('6 load 后 isLocalMode() 仍为 false', env.sandbox.StorageManager.isLocalMode() === false);
    check('6 load 后存档仍是 Web 存档', env.sandbox.DataManager.saveBranch() === 'web');
    check('6 load 后 loadFromLocalFile 分支没有被走到',
        env.sandbox.__localSaves === undefined, () => env.sandbox.__localSaves);
    check('6 load 后替身仍可 require（运行期再调用 isSubscribedApp 不受影响）',
        env.sandbox.require('./greenworks') === greenworks &&
        env.sandbox.require('./greenworks').isSubscribedApp(2961460) === true);
    check('6 load 后再触发一次垫片 tick 也不会恢复 true', (() => {
        env.run('Utils.isNwjs = function () { return true; };', 'late-overwrite');
        env.flushIntervals();
        return env.sandbox.Utils.isNwjs() === false;
    })());
}

// ---------------------------------------------------------------------------
// 7. 幂等
// ---------------------------------------------------------------------------
console.log('\n==== 7 幂等 ====');
{
    const env = bootSession({ withPlugin: false });
    const first = env.sandbox.require;
    const loadsBefore = env.listenerCount('load');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    check('7 重复求值不叠加 require 包装（函数引用不变）', env.sandbox.require === first,
        () => env.sandbox.require === first);
    check('7 重复求值后行为不变', env.sandbox.require('greenworks').isSubscribedApp(1) === true);
    check('7 重复求值后 Boot 语义不变', env.sandbox.Utils.isNwjs() === true &&
        env.sandbox.StorageManager.isLocalMode() === false);
    check('7 幂等哨兵必须真的置位', env.sandbox.__tyranorSteamCompat === true,
        () => env.sandbox.__tyranorSteamCompat);
    check('7 重复求值不重复注册 load 监听', env.listenerCount('load') === loadsBefore,
        () => [loadsBefore, env.listenerCount('load')]);
}

// ---------------------------------------------------------------------------
// 8. 没有可拦截的 require：不广播桌面环境
// ---------------------------------------------------------------------------
console.log('\n==== 8 没有 require 的环境 ====');
{
    const env = makeEnv();
    let threw = null;
    try {
        env.run("window.__tyranorSteam={appId:''};", 'session-config');
        env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    } catch (e) {
        threw = e;
    }
    check('8 求值不抛错（拦截本身不能成为新的失败点）', threw === null,
        () => (threw ? String(threw.message || threw) : null));
    env.run(CORE_STUB, 'rpg_core.js');
    env.flushIntervals();
    // 拦截装不上时既拿不到替身也过不了门槛，此时再广播「这是桌面环境」只会把无关插件
    // 推进桌面分支；正确形态是保持垫片的 false，并留一条 warn。
    check('8 没有 require 时不启用求值期门控（isNwjs 保持 false）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('8 没有 require 时不置就绪标记（哨兵报半套）',
        env.sandbox.__tyranorSteamCompatReady === undefined);
    check('8 留下可诊断的 warn',
        env.warnings().some((message) => message.indexOf('不启用桌面环境模拟') >= 0),
        () => env.warnings());
}

// ---------------------------------------------------------------------------
// 9. 时序：pin 之前 / pin 之后求值插件
// ---------------------------------------------------------------------------
console.log('\n==== 9 时序（pin 前后求值插件）====');
{
    // 9a 核心求值完、本层轮询还没跑：`Utils.isNwjs` 是核心原生实现
    // （require/process 都在 → true），插件直接走成功路径，不抛错。
    const early = bootSession({ withPlugin: false, flush: false });
    let threw = null;
    try {
        early.run(PLUGIN_STUB, 'js/plugins/OrangeGreenworks.js');
    } catch (e) {
        threw = e;
    }
    check('9a 插件在轮询之前求值不抛错', threw === null,
        () => (threw ? String(threw.message || threw) : null));
    check('9a 原生 isNwjs 为 true 时插件同样能拿到替身',
        early.sandbox.OrangeGreenworks.isSubscribedApp(2961460) === true);

    // 9b 最坏时序：垫片 pin 先一步把 isNwjs 钉成 false，本层轮询还没轮到。
    // 此时插件保持默认桩（门槛 false）——与未开启开关时完全一致，不会「半启用」。
    const late = bootSession({ withPlugin: false, flush: false });
    late.run('Utils.isNwjs = function () { return false; };', 'pin-before-compat-tick');
    let lateThrew = null;
    try {
        late.run(PLUGIN_STUB, 'js/plugins/OrangeGreenworks.js');
    } catch (e) {
        lateThrew = e;
    }
    check('9b pin 先到时插件求值不抛错', lateThrew === null,
        () => (lateThrew ? String(lateThrew.message || lateThrew) : null));
    check('9b 此门槛保持 false（与未开启开关时一致，不出现「半启用」状态）',
        late.sandbox.OrangeGreenworks.isSubscribedApp(2961460) === false);
    late.flushIntervals();
    check('9b 后续轮询生效后 isNwjs 为 true（本会话仍按开启处理）',
        late.sandbox.Utils.isNwjs() === true);
}

// ---------------------------------------------------------------------------
// 10. 兜底与清理：60s 放弃轮询、pagehide 清定时器
// ---------------------------------------------------------------------------
console.log('\n==== 10 兜底与清理 ====');
{
    // 核心永远不出现（脚本 404/改名）：60s 兜底必须停掉轮询，否则会常驻整个会话。
    const stuck = makeEnv();
    stuck.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    stuck.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    check('10 核心缺失时本层的 8ms 轮询在等（兜底之前）',
        stuck.registeredDelays().includes(8), () => stuck.registeredDelays());
    check('10 兜底定时器确实是 60s 周期', stuck.timeoutDelays().includes(60000),
        () => stuck.timeoutDelays());
    check('10 兜底定时器不抛错', noThrow(() => stuck.flushTimeouts()) === true);
    check('10 兜底之后本层不再轮询（垫片自己的 100ms pin 不归本层管）',
        !stuck.liveDelays().some((ms) => ms <= 20), () => stuck.liveDelays());

    // 核心正常、但页面永不触发 load：兜底必须主动关闭求值期窗口，
    // 否则 60s 之后 isNwjs 仍回答 true，运行期插件照样能走进桌面分支。
    const noLoad = bootSession({ withPlugin: false });
    check('10 未收到 load 时求值期仍为 true（兜底之前）',
        noLoad.sandbox.Utils.isNwjs() === true, () => noLoad.sandbox.Utils.isNwjs());
    noLoad.flushTimeouts();
    check('10 60s 兜底后 isNwjs 回到 false（不依赖 load）',
        noLoad.sandbox.Utils.isNwjs() === false, () => noLoad.sandbox.Utils.isNwjs());
    check('10 60s 兜底后 isLocalMode 仍为 false',
        noLoad.sandbox.StorageManager.isLocalMode() === false);

    // 只有 Utils、始终没有 StorageManager：60s 兜底要关闭窗口并留出「存档模式未门控」。
    const utilsOnly = makeEnv();
    utilsOnly.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    utilsOnly.run("function Utils() {}", 'rpg_core.js');
    utilsOnly.run("Utils.isNwjs = function () { return false; };", 'core-isnwjs');
    utilsOnly.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    utilsOnly.flushTimeouts();
    check('10 只有 Utils 时兜底后 isNwjs 回到 false',
        utilsOnly.sandbox.Utils.isNwjs() === false, () => utilsOnly.sandbox.Utils.isNwjs());
    check('10 只有 Utils 时留下「StorageManager 未就绪」的 warn',
        utilsOnly.warnings().some((m) => m.indexOf('StorageManager 未就绪') >= 0),
        () => utilsOnly.warnings());

    // 正常会话：页面卸载（换页/重载）时必须清掉**本层**的短周期定时器
    // （垫片自己的 100ms pin 由它自己管，不在本层职责内），并关闭求值期窗口。
    const leaving = bootSession({ withPlugin: false, flush: false });
    check('10 pagehide 之前本层短周期定时器仍在',
        leaving.liveDelays().some((ms) => ms <= 20), () => leaving.liveDelays());
    leaving.fire('pagehide');
    check('10 pagehide 后本层的短周期定时器被清',
        !leaving.liveDelays().some((ms) => ms <= 20), () => leaving.liveDelays());
    check('10 pagehide 后 isNwjs 回到 false（信号不常驻）',
        leaving.sandbox.Utils.isNwjs() === false, () => leaving.sandbox.Utils.isNwjs());
}

// ---------------------------------------------------------------------------
// 11. MZ 形态：`Utils`/`StorageManager` 同样是函数对象、isLocalMode 同样委托 isNwjs
// ---------------------------------------------------------------------------
console.log('\n==== 11 MZ 形态 ====');
{
    const env = bootSession({ core: 'mz', withPlugin: false });
    check('11 MZ 核心同样被门控住（Boot 阶段 isNwjs 为 true）',
        env.sandbox.Utils.isNwjs() === true, () => env.sandbox.Utils.isNwjs());
    check('11 MZ 的 isLocalMode 仍为 false', env.sandbox.StorageManager.isLocalMode() === false);
    check('11 MZ 下 getAppId 仍取会话配置', env.sandbox.require('greenworks').getAppId() === 2961460);
    env.fire('load');
    check('11 MZ 下 load 后 isNwjs 回到 false', env.sandbox.Utils.isNwjs() === false);
}

// ---------------------------------------------------------------------------
// 12. 握手方法不可重定义（game 显式 defineProperty）：退回「赋值 + 每 tick 重申」
// ---------------------------------------------------------------------------
console.log('\n==== 12 isNwjs 不可重定义 ====');
{
    const env = makeEnv();
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    // 核心已求值且把 isNwjs 定义成不可重定义的数据属性（反篡改插件/显式 defineProperty）
    env.run(`
        function Utils() {}
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false,
            writable: true,
            value: function () { return typeof require === 'function' && typeof process === 'object'; }
        });
        function StorageManager() {}
        StorageManager.isLocalMode = function () { return Utils.isNwjs(); };
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    check('12 不可重定义时求值期仍回答 true', env.sandbox.Utils.isNwjs() === true,
        () => env.sandbox.Utils.isNwjs());
    // 垫片 pinIsNwjs 每 100ms 会做一次这样的赋值（它自己用 try/catch 包住）
    env.run('Utils.isNwjs = function () { return false; };', 'pin-overwrite');
    check('12 垫片赋值后不会停在半启用（本层仍在重申 true）',
        (env.flushIntervals(), env.sandbox.Utils.isNwjs()) === true,
        () => env.sandbox.Utils.isNwjs());
    env.fire('load');
    check('12 load 之后恢复 false', env.sandbox.Utils.isNwjs() === false,
        () => env.sandbox.Utils.isNwjs());
}

// ---------------------------------------------------------------------------
// 13. 核心先于本层求值（核心在 `</head>` 的布局）：必须同步生效，不等轮询
// ---------------------------------------------------------------------------
console.log('\n==== 13 核心先于本层 ====');
{
    const env = makeEnv();
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    env.run(CORE_STUB, 'rpg_core.js');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    check('13 求值期立即生效（不等轮询）', env.sandbox.Utils.isNwjs() === true,
        () => env.sandbox.Utils.isNwjs());
    check('13 isLocalMode 同时立即为 false', env.sandbox.StorageManager.isLocalMode() === false);
    check('13 会话配置的 App ID 仍被读到', env.sandbox.require('greenworks').getAppId() === 480);
}

// ---------------------------------------------------------------------------
// 14. 就绪标记与可诊断告警
// ---------------------------------------------------------------------------
console.log('\n==== 14 就绪标记与告警 ====');
{
    const env = bootSession({ withPlugin: false });
    check('14 本层就绪后才置哨兵标记', env.sandbox.__tyranorSteamCompatReady === true);

    // require 都没有（base 垫片只到一半）：不置就绪标记，让哨兵报「半套」
    const noRequire = makeEnv();
    noRequire.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    check('14 没有 require 时不置就绪标记',
        noRequire.sandbox.__tyranorSteamCompatReady === undefined,
        () => noRequire.sandbox.__tyranorSteamCompatReady);

    // 求值期没门控住（插件早于核心装载）：load 时必须留下可检索的 warn
    const slow = bootSession({ withPlugin: false, flush: false });
    slow.fire('load');
    check('14 load 前未能门控时留下 warn（不是静默失效）',
        slow.warnings().some((message) => message.indexOf('load 前未能门控') >= 0),
        () => slow.warnings());
}

// ---------------------------------------------------------------------------
// 15. 没有真 fs 桥（`TyranorFs` 缺失）：不广播桌面环境
// ---------------------------------------------------------------------------
console.log('\n==== 15 没有真 fs ====');
{
    const env = bootSession({ withPlugin: false, realFs: false });
    check('15 缺少 TyranorFs 时求值期不广播桌面环境（isNwjs 保持 false）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('15 isLocalMode 仍为 false（不依赖模拟）',
        env.sandbox.StorageManager.isLocalMode() === false);
    check('15 留下真 fs 相关的 warn',
        env.warnings().some((message) => message.indexOf('真 fs 未就绪') >= 0),
        () => env.warnings());
    check('15 require 替身仍可用（只有门控被取消）',
        env.sandbox.require('./greenworks').isSubscribedApp(2961460) === true);

    // v2 垫片装完真 fs 会写 `__tyranorFsState.real`：没有桥对象但有这个标记时仍视为真 fs
    // （生产里 v2 段不会写出「桥缺失」的标记，这里守的是标记优先于桥对象存在性）。
    const marker = bootSession({ withPlugin: false, fsMarkerOnly: true });
    check('15 __tyranorFsState.real 足以判定真 fs（不再要求 TyranorFs 对象）',
        marker.sandbox.Utils.isNwjs() === true, () => marker.sandbox.Utils.isNwjs());

    // 只有函数形态的「桥」：只可能是游戏自己塞进来的，不能当作真 fs。
    const forged = bootSession({ withPlugin: false, forgedBridge: true });
    check('15 函数形态的 TyranorFs 不被当成真 fs',
        forged.sandbox.Utils.isNwjs() === false, () => forged.sandbox.Utils.isNwjs());

    // 桥对象在、但 v2 段没写成功标记（中途异常）：fs 仍是空桩，不能拿桥兜底。
    const bridgeOnly = bootSession({ withPlugin: false, bridgeOnly: true });
    check('15 只有 TyranorFs 桥、没有 real 标记时不广播',
        bridgeOnly.sandbox.Utils.isNwjs() === false, () => bridgeOnly.sandbox.Utils.isNwjs());
    check('15 该形态同样留下真 fs 相关的 warn',
        bridgeOnly.warnings().some((message) => message.indexOf('真 fs 未就绪') >= 0),
        () => bridgeOnly.warnings());
}

// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// 15b. `__tyranorFsState.real` 写了非 true：不能再退回桥对象判断
// ---------------------------------------------------------------------------
console.log('\n==== 15b 标记否决 ====');
{
    const env = bootSession({ withPlugin: false, fsMarkerFalse: true });
    check('15b 前提：桥对象确实还在（否则本用例退化成「没有桥」）',
        !!env.sandbox.TyranorFs && typeof env.sandbox.TyranorFs === 'object');
    check('15b real:false 时不广播桌面环境（桥对象还在也不行）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('15b 留下真 fs 相关的 warn',
        env.warnings().some((message) => message.indexOf('真 fs 未就绪') >= 0),
        () => env.warnings());
}

// 16. 存档模式钉不住（游戏把 isLocalMode 定义成不可重定义且不可写）：fail-closed
//     注意：16/16b/16c 的 isNwjs 断言会被垫片的 100ms pin 兜底（它是 false），
//     本层 abort 写入的隔离验证在 16d/16e/16g/16k；这三条真正覆盖的是 warn 与定时器收口。
// ---------------------------------------------------------------------------
console.log('\n==== 16 isLocalMode 不可固定 ====');
{
    const env = makeEnv();
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        Utils.isNwjs = function () { return typeof require === 'function' && typeof process === 'object'; };
        function StorageManager() {}
        Object.defineProperty(StorageManager, 'isLocalMode', {
            configurable: false,
            writable: false,
            value: function () { return Utils.isNwjs(); }
        });
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    env.flushIntervals();
    check('16 钉不住存档模式时停止维持（isNwjs 回到 false）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('16 此时 isLocalMode 也随之为 false（不会切本地存档）',
        env.sandbox.StorageManager.isLocalMode() === false);
    check('16 留下 fail-closed 的 warn',
        env.warnings().some((message) => message.indexOf('isLocalMode 无法固定为 false') >= 0),
        () => env.warnings());
    // fail-closed 发生在「就地尝试」阶段时，8ms 轮询不能再装上去：
    // 它靠 pinned.storage 自清，abort 后永远等不到，60s 兜底又会因 !gatingEnabled 早退。
    check('16 fail-closed 后不留本层短周期定时器',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
    env.flushTimeouts();
    check('16 60s 兜底也不会留下本层定时器',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
}

// ---------------------------------------------------------------------------
// 16b 失败发生在后续 tick（核心分批出现）：轮询已被装上去，abort 必须把它清掉
// ---------------------------------------------------------------------------
console.log('\n==== 16b tick 中 fail-closed ====');
{
    const env = makeEnv();
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        Utils.isNwjs = function () { return typeof require === 'function' && typeof process === 'object'; };
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    env.flushIntervals();   // 此时只有 Utils：轮询在等 StorageManager
    check('16b 只出现 Utils 时保持 false（本层不抢先广播）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    env.run(`
        function StorageManager() {}
        Object.defineProperty(StorageManager, 'isLocalMode', {
            configurable: false,
            writable: false,
            value: function () { return Utils.isNwjs(); }
        });
    `, 'rpg_managers.js');
    env.flushIntervals();
    check('16b tick 中 fail-closed 同样停止维持（isNwjs 回 false）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('16b tick 中 fail-closed 后轮询被清掉',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
}

// ---------------------------------------------------------------------------
// 16c 不可重定义的**访问器**（空 setter）：赋值不抛错但什么都没改，必须 fail-closed
// ---------------------------------------------------------------------------
console.log('\n==== 16c isLocalMode 是空 setter 访问器 ====');
{
    const env = makeEnv();
    env.run(POLYFILL_CODE, '__nwjs_polyfill.js');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        Utils.isNwjs = function () { return typeof require === 'function' && typeof process === 'object'; };
        function StorageManager() {}
        Object.defineProperty(StorageManager, 'isLocalMode', {
            configurable: false,
            get: function () { return function alwaysTrue() { return true; }; },
            set: function () {}
        });
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    env.flushIntervals();
    check('16c 空 setter 访问器不会被当成「钉住了」（isNwjs 回 false）',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('16c 留下 fail-closed 的 warn',
        env.warnings().some((message) => message.indexOf('isLocalMode 无法固定为 false') >= 0),
        () => env.warnings());
    check('16c 不留本层短周期定时器',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
}

// ---------------------------------------------------------------------------
// 16d 游戏替换了 window.Utils：abort 仍要处理新对象（pinned.utils 不记录对象身份）
// ---------------------------------------------------------------------------
console.log('\n==== 16d 替换 Utils 后 fail-closed ====');
{
    // 这个用例故意不加载 base 垫片：垫片自己的 100ms pin 会把替换后的 Utils.isNwjs
    // 重新钉成 false，从而掩盖本层是否真的处理了新对象。这里只给一个最小 require，
    // 让 wrapRequire 成功、门控成立，其余行为都在本层内。
    const env = makeEnv();
    env.run("window.require = function (name) { return {}; };", 'stub-require');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        Utils.isNwjs = function () { return true; };
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    // load 时 StorageManager 还没出现：本层在当前 Utils 上装访问器（pinned.utils = true）
    env.fire('load');
    const firstUtils = env.sandbox.Utils;
    const firstDesc = Object.getOwnPropertyDescriptor(firstUtils, 'isNwjs');
    check('16d 前提：load 时已在当前 Utils 上装访问器',
        !!firstDesc && typeof firstDesc.get === 'function', () => firstDesc);
    // 游戏随后整对象替换
    env.run("window.Utils = { isNwjs: function () { return true; } };", 'plugin-replaces-utils');
    check('16d 前提：Utils 确实被整对象替换，旧对象因 booted 读回 false',
        env.sandbox.Utils !== firstUtils && firstUtils.isNwjs() === false);
    // 之后存档模式才出现且钉不住 → abortGating 必须处理**当前**对象
    env.run(`
        window.StorageManager = function StorageManager() {};
        Object.defineProperty(window.StorageManager, 'isLocalMode', {
            configurable: false,
            writable: false,
            value: function () { return true; }
        });
    `, 'rpg_managers.js');
    env.flushIntervals();
    check('16d 替换后的 Utils 也被置为 false',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
    check('16d 仍留下 fail-closed 的 warn',
        env.warnings().some((message) => message.indexOf('isLocalMode 无法固定为 false') >= 0),
        () => env.warnings());
    check('16d abort 后同样不留本层短周期定时器',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
}

// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// 16e. abort 时 isNwjs 已不可改写：诊断不能静默
// ---------------------------------------------------------------------------
console.log('\n==== 16e abort 时 isNwjs 不可改写 ====');
{
    const mk = (coreCode) => {
        const env = makeEnv();
        env.run("window.require=function(){return {};};", 'stub-require');
        env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
        env.run(coreCode, 'rpg_core.js');
        env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
        env.flushIntervals();
        return env;
    };
    // 16e-1 空 setter：赋值被吞，回读必须报出来
    const swallowed = mk(`
        function Utils() {}
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false,
            get: function () { return function alwaysTrue() { return true; }; },
            set: function () {}
        });
        function StorageManager() {}
        Object.defineProperty(StorageManager, 'isLocalMode', {
            configurable: false, writable: false, value: function () { return Utils.isNwjs(); }
        });
    `);
    check('16e 前提：空 setter 访问器下 isNwjs 读回 true、赋值不可能被吞成 false',
        swallowed.sandbox.Utils.isNwjs() === true &&
        Object.getOwnPropertyDescriptor(swallowed.sandbox.Utils, 'isNwjs').configurable === false,
        () => swallowed.sandbox.Utils.isNwjs());
    check('16e 赋值被空 setter 吞掉时回读 warn 必须出现',
        swallowed.warnings().some((m) => m.indexOf('未能置回 false') >= 0), () => swallowed.warnings());
    // 16e-2 不可写数据属性：赋值先抛错，回读与 warn 仍必须执行到
    const frozen = mk(`
        function Utils() {}
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false, writable: false, value: function () { return true; }
        });
        function StorageManager() {}
        Object.defineProperty(StorageManager, 'isLocalMode', {
            configurable: false, writable: false, value: function () { return Utils.isNwjs(); }
        });
    `);
    check('16e 不可写数据属性下 isNwjs 停留在 true（fail-closed 无法回收）',
        frozen.sandbox.Utils.isNwjs() === true, () => frozen.sandbox.Utils.isNwjs());
    check('16e 该路径仍留下「未能置回 false」的 warn（不再静默）',
        frozen.warnings().some((m) => m.indexOf('未能置回 false') >= 0), () => frozen.warnings());
    check('16e 但 abort warn 仍在', 
        frozen.warnings().some((m) => m.indexOf('isLocalMode 无法固定为 false') >= 0), () => frozen.warnings());
}

// ---------------------------------------------------------------------------
// 16f. isNwjs getter 抛错：求值不中断，轮询在 load 后仍活着、60s 兜底清掉
// ---------------------------------------------------------------------------
console.log('\n==== 16f isNwjs getter 抛错 ====');
{
    const env = makeEnv();
    env.run("window.require=function(){return {};};", 'stub-require');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false,
            get: function () { throw new Error('boom'); },
            set: function () {}
        });
        function StorageManager() {}
        StorageManager.isLocalMode = function () { return false; };
    `, 'rpg_core.js');
    let threw = null;
    try { env.run(STEAM_COMPAT_CODE, '__steam_compat.js'); } catch (e) { threw = e; }
    check('16f 求值不抛错（getter 抛错被兜住）', threw === null,
        () => (threw ? String(threw.message || threw) : null));
    env.flushIntervals();
    env.fire('load');
    check('16f 门控不了 Utils 时短周期轮询在 load 后仍活着（未自清）',
        env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
    check('16f load 时留下「未能门控」warn',
        env.warnings().some((m) => m.indexOf('load 前未能门控') >= 0), () => env.warnings());
    check('16f 兜底定时器是 60s 周期', env.timeoutDelays().includes(60000), () => env.timeoutDelays());
    env.flushTimeouts();
    check('16f 60s 兜底后清掉轮询（不常驻整个会话）',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
}

// ---------------------------------------------------------------------------
// 16g 同一对象上游戏重定义 isNwjs：abort 不得调用游戏自己的 setter
// ---------------------------------------------------------------------------
console.log('\n==== 16g 同对象重定义 ====');
{
    const env = makeEnv();
    env.run("window.require = function () { return {}; };", 'stub-require');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        Utils.isNwjs = function () { return true; };
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    // StorageManager 未就绪时先不钉；load 到了之后本层会在当前 Utils 上装访问器
    env.fire('load');
    const pinnedDesc = Object.getOwnPropertyDescriptor(env.sandbox.Utils, 'isNwjs');
    check('16g 前提：load 时已在当前 Utils 上装本层的访问器',
        !!pinnedDesc && typeof pinnedDesc.get === 'function', () => pinnedDesc);
    // 游戏在同一对象上把 isNwjs 换成自己的访问器（记录 setter 调用）
    env.run(`
        window.__gameSetterHits = 0;
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false,
            get: function () { return function () { return true; }; },
            set: function () { window.__gameSetterHits++; }
        });
    `, 'plugin-redefines-isnwjs');
    // 之后存档模式出现且钉不住 → abortGating；当前对象就是被钉的那个，应跳过写入
    env.run(`
        window.StorageManager = function StorageManager() {};
        Object.defineProperty(window.StorageManager, 'isLocalMode', {
            configurable: false, writable: false, value: function () { return true; }
        });
    `, 'rpg_managers.js');
    env.flushIntervals();
    // 这条是 layer-scoped 断言：只证明**本层**的 abort 不写被钉对象（按对象身份跳过）。
    // 生产里 base 垫片自己的 100ms pin 仍会向该对象赋值、可能调用游戏新装的 setter，
    // 因此不能据此下结论说「游戏 setter 永不触发」。
    check('16g abort 不调用游戏自己重定义的 setter',
        env.sandbox.__gameSetterHits === 0, () => env.sandbox.__gameSetterHits);
    check('16g 仍留下 fail-closed 的 warn',
        env.warnings().some((m) => m.indexOf('isLocalMode 无法固定为 false') >= 0), () => env.warnings());
    check('16g 该对象上的取值交给游戏（已知边界：本层不抢回）',
        env.sandbox.Utils.isNwjs() === true, () => env.sandbox.Utils.isNwjs());
}

// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// 16h 兜底赋值被空 setter 吞掉：必须留 warn，且 60s/pagehide 不静默早退
// ---------------------------------------------------------------------------
console.log('\n==== 16h 兜底赋值被吞 ====');
{
    const env = makeEnv();
    env.run("window.require = function () { return {}; };", 'stub-require');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false,
            get: function () { return function alwaysTrue() { return true; }; },
            set: function () {}
        });
        function StorageManager() {}
        StorageManager.isLocalMode = function () { return false; };
    `, 'rpg_core.js');
    let compatThrew = null;
    try { env.run(STEAM_COMPAT_CODE, '__steam_compat.js'); } catch (e) { compatThrew = e; }
    env.flushIntervals();
    check('16h 求值不抛错', compatThrew === null,
        () => (compatThrew ? String(compatThrew.message || compatThrew) : null));
    env.fire('load');
    check('16h load 时留下「无法收口」的 warn',
        env.warnings().some((m) => m.indexOf('无法收口') >= 0), () => env.warnings());
    check('16h 已知边界：空 setter 下取值停在 true',
        env.sandbox.Utils.isNwjs() === true, () => env.sandbox.Utils.isNwjs());
    check('16h boot 后未置 pinned，短周期轮询仍活着（等 60s 兜底）',
        env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
    // pagehide 与 60s 兜底走同一条收口路径：先在这里触发，才能在兜底清定时器之前
    // 观察「短周期轮询确实被 pagehide 清掉」，否则这条断言会被兜底顺带满足。
    // pagehide 先清掉定时器，因此下面那条 60s「清轮询」在本夹具内不再有检测力；
    // 60s 路径自身的 clearInterval 由第 10 节与 16f/16i 覆盖。
    env.fire('pagehide');
    check('16h pagehide 后「无法收口」仍只报一次',
        env.warnings().filter((m) => m.indexOf('无法收口') >= 0).length === 1,
        () => env.warnings());
    check('16h pagehide 后短周期轮询被清',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
    env.flushTimeouts();
    check('16h 60s 兜底后清掉轮询',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
    check('16h 「无法收口」warn 只报一次（不刷屏）',
        env.warnings().filter((m) => m.indexOf('无法收口') >= 0).length === 1,
        () => env.warnings());
}

// ---------------------------------------------------------------------------
// 16i boot 兜底成功、load 前整对象换成 frozen：收口失败必须告警
// ---------------------------------------------------------------------------
console.log('\n==== 16i frozen 替换后收口失败 ====');
{
    const env = makeEnv();
    env.run("window.require = function () { return {}; };", 'stub-require');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        // 不可重定义但可写：本层只能走「赋值 + 回读」的兜底路径
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false,
            writable: true,
            value: function () { return true; }
        });
        function StorageManager() {}
        StorageManager.isLocalMode = function () { return false; };
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    env.flushIntervals();
    // load 前整对象替换成 frozen：赋值会抛 TypeError
    env.run("window.Utils = Object.freeze({ isNwjs: function () { return true; } });", 'plugin-freezes-utils');
    env.fire('load');
    check('16i frozen 对象下 isNwjs 只能停在 true（与关闭开关时相同）',
        env.sandbox.Utils.isNwjs() === true, () => env.sandbox.Utils.isNwjs());
    check('16i load 时留下「无法收口」的 warn（赋值抛错路径也要告警）',
        env.warnings().some((m) => m.indexOf('无法收口') >= 0), () => env.warnings());
    env.flushTimeouts();
    check('16i 60s 兜底 warn 说明当前值仍是 true（不再谎称已关闭）',
        env.warnings().some((m) => m.indexOf('未能门控') >= 0 && m.indexOf('当前值 true') >= 0),
        () => env.warnings());
    check('16i 60s 兜底后清掉轮询',
        !env.liveDelays().some((ms) => ms <= 20), () => env.liveDelays());
}

// ---------------------------------------------------------------------------
// 16j 兜底赋值成功路径：不得误报，load 后轮询必须清掉
// ---------------------------------------------------------------------------
console.log('\n==== 16j 兜底赋值成功 ====');
{
    const env = makeEnv();
    env.run("window.require = function () { return {}; };", 'stub-require');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    env.run(`
        function Utils() {}
        // 不可重定义但可写：只能走「赋值 + 回读」的兜底路径
        Object.defineProperty(Utils, 'isNwjs', {
            configurable: false, writable: true,
            value: function () { return true; }
        });
        function StorageManager() {}
        StorageManager.isLocalMode = function () { return Utils.isNwjs(); };
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    env.flushIntervals();
    const warningsBeforeLoad = env.warnings().length;
    env.fire('load');
    const loadWarnings = env.warnings().slice(warningsBeforeLoad);
    check('16j 兜底赋值成功时求值期不报「无法收口」',
        !env.warnings().some((m) => m.indexOf('无法收口') >= 0), () => env.warnings());
    check('16j load 不应误报「load 前未能门控」',
        !loadWarnings.some((m) => m.indexOf('load 前未能门控') >= 0), () => loadWarnings);
    check('16j load 后兜底路径的 8ms 轮询应被清掉',
        (env.flushIntervals(), !env.liveDelays().some((ms) => ms <= 20)), () => env.liveDelays());
    check('16j load 后 isNwjs 回到 false',
        env.sandbox.Utils.isNwjs() === false, () => env.sandbox.Utils.isNwjs());
}

// ---------------------------------------------------------------------------
// 16k 已知边界：替换后又换回原对象——abort 按对象身份跳过写入
// ---------------------------------------------------------------------------
console.log('\n==== 16k 替换后又换回原对象 ====');
{
    const env = makeEnv();
    env.run("window.require = function () { return {}; };", 'stub-require');
    env.run("window.__tyranorSteam={appId:'480'};", 'session-config');
    // 核心只定义 Utils（普通可写属性），没有 StorageManager：load 时本层在当前
    // 对象上装访问器，并把 gatedUtils 记成这个旧对象。
    env.run(`
        function Utils() {}
        Utils.isNwjs = function () { return true; };
    `, 'rpg_core.js');
    env.run(STEAM_COMPAT_CODE, '__steam_compat.js');
    env.fire('load');
    env.run('window.__firstUtils = window.Utils;', 'save-first-utils');
    // 插件整对象替换，随后在本层钉过的**旧对象**上装不可重定义的记录 setter。
    env.run("window.Utils = { isNwjs: function () { return true; } };", 'plugin-replaces-utils');
    env.run(`
        window.__oldSetterHits = 0;
        Object.defineProperty(window.__firstUtils, 'isNwjs', {
            configurable: false,
            get: function () { return function () { return true; }; },
            set: function () { window.__oldSetterHits++; }
        });
    `, 'plugin-redefines-isnwjs-on-old-object');
    // 再换回旧对象：它仍是本层的 gatedUtils，abort 必须按身份跳过写入。
    env.run('window.Utils = window.__firstUtils;', 'plugin-restores-old-utils');
    env.run(`
        window.StorageManager = function StorageManager() {};
        Object.defineProperty(window.StorageManager, 'isLocalMode', {
            configurable: false, writable: false,
            value: function () { return true; }
        });
    `, 'rpg_managers.js');
    env.flushIntervals();
    check('16k 已知边界：abort 按对象身份跳过写入（不调用游戏 setter）',
        env.sandbox.__oldSetterHits === 0, () => env.sandbox.__oldSetterHits);
    check('16k 已知边界：值停在 true（本层不抢回被钉对象）',
        env.sandbox.Utils.isNwjs() === true, () => env.sandbox.Utils.isNwjs());
    check('16k 前提：abort 主 warn 恰好一次',
        env.warnings().filter((m) => m.indexOf('isLocalMode 无法固定为 false') >= 0).length === 1,
        () => env.warnings());
    check('16k 不产生「未能置回 false」',
        !env.warnings().some((m) => m.indexOf('未能置回 false') >= 0),
        () => env.warnings());
}

// ---------------------------------------------------------------------------
// 17. 已知边界：求值期被插件捕获的 isNwjs 不可回收（当前行为，钉住以免误以为能收口）
// ---------------------------------------------------------------------------
console.log('\n==== 17 捕获式引用不可回收 ====');
{
    const env = bootSession({ withPlugin: false });
    env.run('window.__capturedIsNwjs = Utils.isNwjs; window.__capturedValue = Utils.isNwjs();', 'plugin-capture');
    env.fire('load');
    check('17 恢复点之后直接读为 false', env.sandbox.Utils.isNwjs() === false);
    check('17 求值期捕获的调用结果仍是 true（设计上不可回收）',
        env.sandbox.__capturedValue === true, () => env.sandbox.__capturedValue);
    check('17 求值期捕获的函数仍返回 true（同上）',
        env.sandbox.__capturedIsNwjs() === true, () => env.sandbox.__capturedIsNwjs());
}

// ---------------------------------------------------------------------------
// 18. 语言映射：navigator.language / languages 决定 getCurrentGameLanguage()
// ---------------------------------------------------------------------------
console.log('\n==== 18 语言映射 ====');
{
    const langOf = (options) => {
        const env = bootSession(Object.assign({ withPlugin: false }, options));
        return env.sandbox.require('greenworks').getCurrentGameLanguage();
    };
    check('18 zh-CN -> schinese', langOf({}) === 'schinese');
    check('18 zh-TW -> tchinese（繁体分支）', langOf({ navigatorLanguage: 'zh-TW' }) === 'tchinese');
    check('18 zh-Hant -> tchinese', langOf({ navigatorLanguage: 'zh-Hant' }) === 'tchinese');
    check('18 ja-JP -> japanese', langOf({ navigatorLanguage: 'ja-JP' }) === 'japanese');
    // 空 language 时回退到 languages[0]；两者都拿不到时按 english
    check('18 空 language 回退 languages[0]（ko-KR -> koreana）',
        langOf({ navigatorLanguage: '', navigatorLanguages: ['ko-KR', 'en-US'] }) === 'koreana');
    check('18 完全没有 navigator.language 时按 english',
        langOf({ navigatorLanguage: undefined }) === 'english');
}

// ---------------------------------------------------------------------------
// 19. MZ 形态：同一份资产在 MZ 会话的插件成功路径 / 无真 fs
// （MZ corescript 未入库，这里用同形桩；不代表真实 MZ 核心行为）
// ---------------------------------------------------------------------------
console.log('\n==== 19 MZ 会话 ====');
{
    const mz = bootSession({ core: 'mz', withPlugin: true });
    check('19 MZ 插件成功路径（isSubscribedApp 恒真）',
        mz.sandbox.OrangeGreenworks.isSubscribedApp(2961460) === true);
    mz.fire('load');
    check('19 MZ 恢复点之后直接读 isNwjs 为 false', mz.sandbox.Utils.isNwjs() === false);

    const mzNoFs = bootSession({ core: 'mz', withPlugin: false, realFs: false });
    check('19 MZ 无 TyranorFs 时同样不广播',
        mzNoFs.sandbox.Utils.isNwjs() === false, () => mzNoFs.sandbox.Utils.isNwjs());
}

console.log('\n' + (failed === 0 ? '全部通过（' + total + ' 项）' : '失败 ' + failed + ' / ' + total + ' 项'));
process.exit(failed === 0 ? 0 : 1);
