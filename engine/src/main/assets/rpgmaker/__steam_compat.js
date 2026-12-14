// RPG Maker MV/MZ 的 Steam 客户端兼容层（可选会话，默认关闭）
//
// 注入位置：`</head>` 之前、NW.js 垫片之后，只在设置里显式打开「Steam 客户端兼容」
// 时由 RpgMakerActivity 追加。**只对 v2 会话生效**（MV `v2` / MZ `v2`）：v1 没有真 fs
// 桥（`TyranorFs` 只在 v2 注册），把 `Utils.isNwjs()` 补成 true 会让 v1 的插件在求值期
// 走进「桌面 fs」分支却拿到空桩，那比不通过校验更难查；v0 会话根本不经过本宿主。
//
// 为什么需要它：部分 Steam 商业作品在开场就用 OrangeGreenworks 一类插件查询 Steam
// 所有权（`OrangeGreenworks.isSubscribedApp(appId)`），非 Steam 环境下直接提示并
// `SceneManager.goto(Scene_Title)`。游戏侧有两道门：
//   1) `if (Utils.isNwjs())` —— 只有 NW.js 桌面会话才去 require greenworks；
//   2) `require('./greenworks')` —— 取不到原生模块时插件保留默认桩（恒 false）。
// 本层把这两道门补成 Steam 桌面形态：
//   - `require('greenworks')` 及 JoiPlay 同款路径别名返回宿主内置替代模块；
//   - 游戏脚本求值期 `Utils.isNwjs()` 回答 true；
//   - `StorageManager.isLocalMode()` 恒为 false（存档仍走宿主 Web 存档，不落盘）；
//     钉不住时 fail-closed 停止广播桌面环境（`require` 替身仍在），不留下「isLocalMode 可能为 true」的求值期。
//
// 为什么 isNwjs 只在「求值期」为 true：**不是**为了存档——存档模式由下一段的
// `isLocalMode` 访问器单独钉死（否则 `__rpg_v12.js` 的存档身份判定会切到本地文件模式）。
// 真正的理由是限制爆炸半径：`isNwjs` 为 true 会激活**所有**插件求值期的桌面分支
// （v2 的 `TyranorFs` 是真文件系统，读文件、写日志、改配置都会真的落到游戏目录）。
// 只在求值期回答 true，运行期（`window.load` 之后）立即回到 false，与开关关闭时的
// 运行期行为一致。代价（已知边界）：**晚于 load 才调用 `Utils.isNwjs()` 的插件**
// 看不到 Steam 环境——依赖「求值期复制闭包」的实现（如 OrangeGreenworks）不受影响。
//
// 恢复点绑在 `window.load`：动态 `appendChild + async=false` 的脚本按 HTML 规范必在
// load 前执行完，而 `SceneManager.run(Scene_Boot)` 在 `main.js` 的 `window.onload` 里，
// 本层在 `</head>` 注册的 load 监听先于它执行。若某版本把插件装载推到 load 之后，
// 本层会静默失效（门槛保持 false，与关闭态一致）：`load` 只在「求值期没能门控住」时
// 留一条 warn，插件晚于 load 才求值不会有额外提示（已知边界）。
//
// 时序约束（与既有垫片同因）：游戏核心的 `Utils` / `StorageManager` 在 `</head>`
// 之后才定义，且 MV/MZ 里都是 `function Utils(){}` 形态（不能用 window 属性拦截），
// 所以先直接就地尝试一次，再以 8ms 轮询等待它们出现，把握手方法换成访问器。
// 8ms 远小于垫片 100ms 的 pin，插件求值（几十毫秒之后）稳定看得到 true。
//
// 门控的前提与收口（任何一条不满足都不广播桌面环境）：
//   - `require` 拦截必须装上；
//   - 真 fs 就绪：只认 v2 垫片写的 `window.__tyranorFsState.real === true`（它在 fs 接到
//     `TyranorFs` 桥之后才写）；标记缺失时 fs 只是空桩，不拿桥存在性兜底；
//   - `StorageManager.isLocalMode` 必须能被**回读确认**为 false（不可重定义、不可写、
//     或带空 setter 的访问器时 **fail-closed**：不再维持本次模拟并 warn，不让 `isLocalMode()`
//     在求值期返回 true 去切本地存档）；
//   - 60s 未收到 `load` 或触发 `pagehide` 时主动收口，桌面信号不常驻。
//
// 已知边界（设计上不回收）：
//   - 插件在求值期把 `Utils.isNwjs` **函数或返回值**存到自己的变量里，恢复点无法回收
//     已交出的那个 `true`；本层只能保证「此后再读 `Utils.isNwjs()`」回到 false。
//   - 两个访问器保留 `configurable: true`：游戏若在求值期后自行 `defineProperty` 覆盖，
//     本层不会抢回（与既有垫片 pin 的暴露面相同），`isLocalMode` 的钉死也可能被同一手法改写。
//   - 门控只钉一次：游戏若在 pin 之后**整对象替换** `StorageManager`，新对象不再被钉
//     （`Utils` 被替换时 abort 只对未被本层钉过、或已被整对象替换的当前 `Utils` 写 false；换回被钉对象时跳过，避免触发游戏 setter，见 `abortGating`）。
//   - 云存档文件接口一律返回失败（没有 Steam 云；伪造「写成功」会让插件跳过自己的
//     存档回退，重开即丢数据）。
//
// 本层不做的事：不注册 `steamworks.js`（Archeia/ceifa 那套 API 与 greenworks 不同
// 形，伪造只会把「模块缺失」换成更难查的 TypeError）；不接管 `nw.gui`、渲染器或
// 存档路径；不读写任何游戏文件。
(function () {
    "use strict";
    if (window.__tyranorSteamCompat) return;
    window.__tyranorSteamCompat = true;

    var LOG = "[tyranor-steam]";
    var cfg = window.__tyranorSteam || {};
    var hostAppId = Number(cfg.appId) || 0;
    // load 之后为 true：isNwjs 从「模拟桌面」回到「WebView 常规会话」
    var booted = false;
    // 诊断用：load 是否真的到过（60s 兜底据此区分「没等到 load」与「load 后仍不可收口」）。
    var loadSeen = false;
    var trueFn = function () { return true; };
    var falseFn = function () { return false; };
    // utils/storage：握手方法已定（访问器已装，或兜底赋值已到终态）
    var pinned = { utils: false, storage: false };
    // 装访问器的那个对象。abort 时用它区分「当前 Utils 是否被整对象替换」：
    // 只有替换过（或本来就是兜底赋值路径）才需要写 false，免得打到游戏自己重定义的 setter。
    var gatedUtils = null;
    // 兜底赋值路径（不可重定义）下「求值期确实门控过」的记录：区分诊断用，不参与取值。
    var assigned = { utils: false };
    // 兜底赋值被吞（空 setter / 不可写）时只告警一次：此时本层无法收口，
    // 60s 与 pagehide 仍会再试，但结果不会变。
    var utilsUngovernable = false;
    // 定时器句柄要早于任何 pin 逻辑声明：fail-closed 可能在「就地尝试」阶段发生，
    // 那时若句柄还没声明，abortGating() 的 clearInterval 只能清掉一个不存在的定时器。
    var pinTimer = 0;
    var logged = {};

    function logOnce(message) {
        if (logged[message]) return;
        logged[message] = true;
        try { console.log(LOG + " " + message); } catch (e) {}
    }

    function warn(message) {
        try { console.warn(LOG + " " + message); } catch (e) {}
    }

    // ---------------------------------------------------------------------
    // 1. Steamworks 替身模块（greenworks 形态）
    // ---------------------------------------------------------------------
    var steamId = {
        accountId: 0,
        staticAccountId: "0",
        steamId: "76561197960265728",
        screenName: "Player",
        nickname: "Player",
        level: 1,
        isOnline: true
    };

    // Steam 客户端语言名（greenworks 的 getCurrentUILanguage / getCurrentGameLanguage 返回值）。
    // 真机拿不到 Steam 客户端，退而用 WebView 的 `navigator.language`（通常等于系统/应用
    // 语言，不是 Steam 客户端语言）：固定回 english 会让按 getGameLanguage() 切资源/字体的
    // 作品在中文、日文设备上落到英文分支。
    var LANGUAGE_BY_PREFIX = {
        en: "english", ja: "japanese", ko: "koreana", zh: "schinese",
        fr: "french", de: "german", es: "spanish", ru: "russian",
        pt: "portuguese", it: "italian", pl: "polish", tr: "turkish",
        th: "thai", vi: "vietnamese", uk: "ukrainian", cs: "czech",
        nl: "dutch", sv: "swedish", no: "norwegian", da: "danish",
        fi: "finnish", hu: "hungarian", ro: "romanian", bg: "bulgarian",
        el: "greek", id: "indonesian"
    };

    function hostLanguage() {
        var tag = "";
        try {
            tag = String((navigator && (navigator.language ||
                (navigator.languages && navigator.languages[0]))) || "");
        } catch (e) {}
        var lower = tag.toLowerCase();
        var prefix = lower.split(/[-_]/)[0];
        if (prefix === "zh") {
            // 繁体区（TW/HK/MO 或显式 Hant）按繁体回报
            if (/(^|[-_])hant($|[-_])/.test(lower) || /[-_](tw|hk|mo)([-_]|$)/.test(lower)) return "tchinese";
            return "schinese";
        }
        return LANGUAGE_BY_PREFIX[prefix] || "english";
    }

    var uiLanguage = hostLanguage();

    function callCallback(callback, value) {
        if (typeof callback !== "function") return;
        try { callback(value); } catch (e) { warn("callback threw: " + ((e && e.message) || e)); }
    }

    // greenworks 的回调是**最后一个参数**（`fileWrite(name, buffer, length, cb)`），
    // 所以不能按固定位置取，否则带回调的插件会一直等不到结果。
    function lastCallbackArg(args) {
        return args.length ? args[args.length - 1] : null;
    }

    // 云存档：本层没有实现 Steam 云。**文件接口一律如实返回失败**，而不是先回
    // 「写成功」再只存在文档内存里——插件可能把这次 ack 当成「已经存好了」而跳过
    // 自己的存档回退，重开游戏就丢了。失败让插件走它原本的存档路径。
    function cloudWrite(name, length) {
        logOnce("cloud fileWrite(" + String(name) + ") -> false");
        callCallback(lastCallbackArg(arguments), false);
        return false;
    }
    function cloudRead(name) {
        callCallback(lastCallbackArg(arguments), null);
        return null;
    }

    var api = {
        // 生命周期与身份
        initAPI: function () { logOnce("initAPI() -> true"); return true; },
        init: function () { return true; },
        isSteamRunning: trueFn,
        restartAppIfNecessary: falseFn,
        shutdown: function () {},
        runCallbacks: function () {},
        getAppId: function () { return hostAppId; },
        getAppBuildId: function () { return 0; },
        getSteamId: function () { return steamId; },
        getAppOwner: function () { return steamId; },
        getCurrentUILanguage: function () { return uiLanguage; },
        getCurrentGameLanguage: function () { return uiLanguage; },
        getPersonaName: function () { return steamId.screenName; },
        getNumberOfPlayers: function () { return 1; },
        getFriendCount: function () { return 0; },
        getFriendPersonaName: function () { return steamId.screenName; },
        setRichPresence: function () { return true; },
        clearRichPresence: function () { return true; },
        // 本作与同类作品的实际门槛
        isSubscribedApp: function (appId) {
            logOnce("isSubscribedApp(" + appId + ") -> true");
            return true;
        },
        isAppInstalled: trueFn,
        // DLC 与安装态按「没有附带 DLC 资源」处理：所有权门槛是 isSubscribedApp，
        // 谎称安装会让作品去读并不存在的 DLC 文件（v2 的 fs 是真的），代价比少解锁内容高。
        isDLCInstalled: falseFn,
        getDLCCount: function () { return 0; },
        installDLC: function () {},
        uninstallDLC: function () {},
        // 成就 / 统计
        activateAchievement: function (name, success) {
            logOnce("activateAchievement(" + name + ")");
            callCallback(success);
        },
        getAchievement: function (name, success) {
            callCallback(success, false);
            return false;
        },
        clearAchievement: function (name, success) { callCallback(success); },
        getNumberOfAchievements: function () { return 0; },
        getStatInt: function () { return 0; },
        getStatFloat: function () { return 0; },
        setStat: function () { return true; },
        storeStats: function () { return true; },
        resetAllStats: function () { return true; },
        // 覆盖层
        activateGameOverlay: function () {},
        isGameOverlayEnabled: trueFn,
        activateOverlayToStore: function () {},
        activateGameOverlayToWebPage: function () {},
        // 云存档：默认回答「未启用」——本层没有实现 Steam 云，谎称启用会把游戏引到
        // 「云端无存档」的清理/覆盖分支；文件接口则一律返回失败（见上面的说明）。
        isCloudEnabled: falseFn,
        isCloudEnabledForUser: falseFn,
        setCloudEnabledForApp: function () {},
        fileWrite: cloudWrite,
        fileWriteAsync: cloudWrite,
        fileRead: cloudRead,
        fileReadAsync: cloudRead,
        fileExists: falseFn,
        // greenworks 的 `fileDelete(name, callback)` 也带回调：不回调会让等结果的插件挂住。
        fileDelete: function (name) { callCallback(lastCallbackArg(arguments), false); return false; },
        getCloudQuota: function (success) { callCallback(success, { totalBytes: 0, availableBytes: 0 }); },
        // 创意工坊：统一按「无可订阅内容」返回，避免列表页抛错
        ugcGetItemCount: function () { return 0; },
        ugcGetItems: function () { return []; },
        ugcGetUserItems: function () { return []; },
        ugcGetItemState: function () { return 0; },
        ugcGetItemInstallInfo: function () { return null; },
        ugcDownloadItem: function (id, success) { callCallback(success); },
        ugcPublish: function (options, success) { callCallback(success, 0); },
        ugcDelete: function () { return true; },
        // greenworks 的 FriendFlags 是枚举对象；插件直接读 `FriendFlags.Immediate`
        FriendFlags: {
            None: 0, Blocked: 1, FriendshipRequested: 2, Immediate: 4, ClanMember: 8,
            OnGameServer: 16, RequestingFriendship: 128, RequestingInfo: 256,
            Ignored: 512, IgnoredFriend: 1024, Suggested: 2048, All: 65535
        },
        _tyranorFake: true
    };

    // 未建模的 greenworks API 一律返回「不抛错的桩」：真原生模块缺失时游戏会直接
    // TypeError（比不兼容更难查），这里让未覆盖的方法退化成 no-op。桩会把末位回调
    // 按 null 调用一次——插件若在等回调，宁可拿到「没有结果」也不要卡死 boot。
    // 少数需要「存在性探测」的名字必须保持 undefined，否则会改变插件分支：
    //   then/catch/finally —— 模块被 Promise.resolve / await 处理时会卡住；
    //   toJSON/inspect/asymmetricMatch —— 调试与断言工具会调用它们；
    //   __esModule/default —— ESM 与 Babel 互操作探测会据此改变分支。
    var ABSENT = { then: 1, catch: 1, finally: 1, toJSON: 1, inspect: 1, asymmetricMatch: 1, __esModule: 1, default: 1 };
    var unknownStubs = {};
    function unknownStub(prop) {
        if (!unknownStubs[prop]) {
            unknownStubs[prop] = function () {
                logOnce("unsupported greenworks API: " + prop);
                callCallback(lastCallbackArg(arguments), null);
                return null;
            };
        }
        return unknownStubs[prop];
    }
    var greenworks = typeof Proxy === "function" ? new Proxy(api, {
        get: function (target, prop) {
            if (prop in target) return target[prop];
            if (typeof prop === "symbol") return undefined;
            if (ABSENT[prop]) return undefined;
            return unknownStub(prop);
        },
        // `get` 返回桩、`has` 也必须回答 true，否则「先探测再调用」的插件会依据
        // `'name' in greenworks` 走进「模块不支持该功能」分支。
        has: function (target, prop) {
            if (prop in target) return true;
            if (typeof prop === "symbol" || ABSENT[prop]) return false;
            return true;
        }
    }) : api;

    // ---------------------------------------------------------------------
    // 2. require 拦截：只接管 greenworks 及其路径别名
    // ---------------------------------------------------------------------
    // JoiPlay 注册的四个别名（`greenworks` / `./greenworks` /
    // `./greenworks/greenworks` / `./js/libs/greenworks`）再加上常见的相对写法；
    // 判定同时容忍 `../`、`\` 与 `.js` 后缀，末段名不是 greenworks 的一律放行
    // （`./lib/greenworks-win64` 这类原生绑定不该被替换）。
    var EXACT = {
        "greenworks": 1, "./greenworks": 1, "../greenworks": 1,
        "greenworks.js": 1, "./greenworks.js": 1, "../greenworks.js": 1,
        "./greenworks/greenworks": 1, "js/libs/greenworks": 1, "./js/libs/greenworks": 1,
        "lib/greenworks": 1, "./lib/greenworks": 1
    };

    function isGreenworksRequest(name) {
        if (typeof name !== "string") return false;
        if (EXACT[name] === 1) return true;
        var normalized = name.replace(/\\/g, "/");
        // 只对「路径形态」的请求做末段名判定：裸模块名交给上面的精确表，
        // 避免把某个毫不相干的裸包名也吃掉。
        var pathLike = normalized.charAt(0) === "." || normalized.charAt(0) === "/" ||
            /^[a-zA-Z]:\//.test(normalized) || normalized.indexOf("/") >= 0;
        if (!pathLike) return false;
        var segments = normalized.split("/");
        var last = "";
        for (var i = segments.length - 1; i >= 0; i--) {
            var seg = segments[i];
            if (!seg || seg === "." || seg === "..") continue;
            last = seg.toLowerCase().replace(/\.(js|cjs|json)$/, "");
            break;
        }
        return last === "greenworks";
    }

    function wrapRequire() {
        var raw = window.require;
        if (typeof raw !== "function") return false;
        if (raw.__tyranorSteamCompatWrapped) return true;
        var patched = function (name) {
            try {
                if (isGreenworksRequest(name)) {
                    logOnce("require(" + name + ") -> built-in greenworks module");
                    return greenworks;
                }
            } catch (e) {
                // 拦截本身不能成为新的失败点：判定异常时按原实现继续
            }
            return raw.apply(this, arguments);
        };
        patched.__tyranorSteamCompatWrapped = true;
        // 保留原 require 上的扩展属性（`resolve` / `cache` 等）；
        // 其中 `resolve` 也要接管——用 `require.resolve('greenworks')` 做能力探测的
        // 插件否则会拿到 MODULE_NOT_FOUND，与调用侧行为相反。
        try {
            for (var key in raw) {
                if (Object.prototype.hasOwnProperty.call(raw, key)) patched[key] = raw[key];
            }
        } catch (e) {}
        if (typeof raw.resolve === "function") {
            patched.resolve = function (name) {
                try { if (isGreenworksRequest(name)) return String(name); } catch (e) {}
                return raw.resolve.apply(raw, arguments);
            };
        }
        try {
            window.require = patched;
            if (typeof globalThis !== "undefined" && globalThis !== window) globalThis.require = patched;
        } catch (e) {
            return false;
        }
        return true;
    }

    // 真文件系统是否就绪：**只认** v2 垫片写的成功标记 `__tyranorFsState.real`。
    // 该标记在 fs 真正接到 `TyranorFs` 桥之后才写（`__nwjs_polyfill_v2.js` 末尾），所以
    // 缺失或 `real !== true` 都说明 fs 仍是空桩。不能用「桥对象存在」兜底：桥是宿主
    // 无条件注册的，用它兜底会让「v2 段中途异常」这种降级形态也拿到门控。
    function hasRealFs() {
        try {
            var state = window.__tyranorFsState;
            return !!(state && typeof state === "object" && state.real === true);
        } catch (e) {
            return false;
        }
    }

    var requireWrapped = wrapRequire();
    if (!requireWrapped) {
        warn("require 不可用，greenworks 替身不会生效；本次会话不启用桌面环境模拟");
    }
    // 广播「这是桌面环境」需要两个前提，缺一不可：
    // 1) require 拦截已装上——否则既拿不到 greenworks 替身，也过不了 Steam 门槛，
    //    isNwjs 回答 true 唯一的作用是把无关插件推进桌面分支；
    // 2) 真 fs 就绪：只认 v2 垫片写的 `__tyranorFsState.real === true`（桥存在性不作数，
    //    宿主会无条件注册桥；见 `hasRealFs`）。
    var gatingEnabled = requireWrapped && hasRealFs();
    if (requireWrapped && !gatingEnabled) {
        warn("真 fs 未就绪（__tyranorFsState.real 缺失或非 true）；本次会话不启用桌面环境模拟");
    }

    // Fail-closed：门控一旦无法维持（存档模式钉不住等），立即停止维持模拟。
    // 三条路径分别处理：访问器路径由 getter 读 gatingEnabled 立即返回 false；
    // 兜底赋值路径在这里补一次 false 赋值；两条都不可用（不可重定义且不可写）时
    // 只能保持核心原生实现——这与关闭开关时的既有竞态相同，靠这条 warn 暴露。
    function abortGating(reason) {
        if (!gatingEnabled) return;
        gatingEnabled = false;
        warn(reason + "；本次会话不再维持桌面环境模拟");
        try {
            // 只有「当前对象不是被钉的那个」时才需要写：被钉对象上的访问器 getter 已经随
            // gatingEnabled 返回 false，再写一次会调用**游戏自己的** setter（若它事后重定义过），
            // 与「游戏自行覆盖后本层不会抢回」的边界相抵。整对象替换后新对象没被钉过，必须写。
            var utils = window.Utils;
            if (utils && utils !== gatedUtils) {
                var restored = false;
                // 赋值与回读必须分开 try：属性不可写时严格模式赋值会抛错，共用一个 try 会把
                // 回读与这条 warn 一起跳过，fail-closed 就退化成静默失败。
                try { utils.isNwjs = falseFn; } catch (eAssign) {}
                try { restored = utils.isNwjs() === false; } catch (eRead) { restored = false; }
                if (!restored) {
                    warn("Utils.isNwjs 未能置回 false（属性不可写或被游戏接管）；与关闭开关时相同");
                }
            }
        } catch (e) {}
        try { clearInterval(pinTimer); } catch (e) {}
    }

    // ---------------------------------------------------------------------
    // 3. 求值期的门控：isNwjs=true / isLocalMode=false
    // ---------------------------------------------------------------------
    function pinIsNwjs() {
        if (!gatingEnabled || pinned.utils) return;
        var utils = window.Utils;
        if (!utils || (typeof utils !== "function" && typeof utils !== "object")) return;
        if (typeof utils.isNwjs !== "function") return;
        // 广播 true 的前提是存档模式已经钉住：原生 `isLocalMode()` 通常直接委托
        // `Utils.isNwjs()`，提前广播就等于让它在同 tick 内跟着变 true。
        // 收口方向（booted / gating 已取消）不需要这个前提。
        if (!booted && !pinned.storage) return;
        try {
            Object.defineProperty(utils, "isNwjs", {
                configurable: true,
                enumerable: true,
                get: function () { return (booted || !gatingEnabled) ? falseFn : trueFn; },
                // 垫片每 100ms 会把 isNwjs 重新钉成 false；这里吞掉赋值，
                // 由 booted 决定本会话的取值（load 之后仍是 false，语义不变）
                set: function () {}
            });
            pinned.utils = true;
            // 记下被钉的对象：abort 时只有它被整对象替换才需要写 false。
            gatedUtils = utils;
            return;
        } catch (e) {
            // 属性被 game/插件显式定义成不可重定义：只能退回赋值。
            logOnce("Utils.isNwjs 不可重定义，退回「赋值 + 每 tick 重申」");
        }
        // 兜底路径必须回读：属性不可写时赋值会被严格模式拒绝，带空 setter 时则被吞掉，
        // 两种都「没有抛到调用方或没有生效」。赋值与回读分开 try，抛错也要走到告警。
        var wantFalse = booted;
        try { utils.isNwjs = wantFalse ? falseFn : trueFn; } catch (e2) {}
        var applied = false;
        try {
            if (wantFalse) {
                applied = utils.isNwjs() === false;
            } else {
                // boot 方向读回 true 不能证明赋值生效（空 setter 的 getter 也会返回 true），
                // 按函数身份判断：数据属性上会原样存下 trueFn。
                applied = utils.isNwjs === trueFn;
            }
        } catch (e3) {
            applied = false;
        }
        if (!applied) {
            // 只有「收口方向」失败值得告警：boot 方向读到 false 说明属性已被别处钉住，
            // 那是正常竞态，交给 load 处的「未能门控」诊断。
            if (wantFalse && !utilsUngovernable) {
                utilsUngovernable = true;
                warn("Utils.isNwjs 无法收口（赋值被吞或属性不可写），取值与关闭开关时相同");
            }
            return;
        }
        // 关键区别：boot 期间**不置 pinned**，让 8ms 轮询持续把 true 重申回去
        // （否则垫片的 100ms pin 一赋值，本层就再也不改回来，会话停在
        // 「替身生效但 isNwjs 恒 false」的半启用状态）。load 之后这次赋值即终态。
        // 另外记一笔「确实门控过」：这条兜底路径靠每 tick 重申，`pinned.utils` 要等到
        // load 才置真，若只看它，`load` 处会误报「未能门控」。
        if (!booted) assigned.utils = true;
        if (booted) pinned.utils = true;
    }

    function pinLocalMode() {
        if (!gatingEnabled || pinned.storage) return;
        var storage = window.StorageManager;
        if (!storage || (typeof storage !== "function" && typeof storage !== "object")) return;
        if (typeof storage.isLocalMode !== "function") return;
        // 先看描述符：不可重定义、且（是访问器或不可写）时，赋值与定义都改不掉它。
        // 这一步不能省：只做「试写 + 回读」时，回读可能正好落在 isNwjs 还没被广播成
        // true 的时刻（垫片 pin 之后），于是把钉不住误判成钉住了。
        var pinnable = true;
        try {
            var desc = Object.getOwnPropertyDescriptor(storage, "isLocalMode");
            if (desc && desc.configurable === false) {
                if (typeof desc.get === "function" || typeof desc.set === "function") pinnable = false;
                else if (desc.writable === false) pinnable = false;
            }
        } catch (eDesc) {
            pinnable = false;
        }
        if (pinnable) {
            try {
                Object.defineProperty(storage, "isLocalMode", {
                    configurable: true,
                    enumerable: true,
                    // 与 __nwjs_polyfill.js 的既有语义一致：存档始终走 Web 存档，
                    // 即便求值期 isNwjs 为 true 也不切换本地文件模式
                    get: function () { return falseFn; },
                    set: function () {}
                });
            } catch (e) {
                // 属性被 game/插件显式定义成不可重定义：退回赋值。
                try { storage.isLocalMode = falseFn; } catch (e2) {}
            }
        }
        // 回读确认：覆盖 Proxy / defineProperty 假成功 / 被空 setter 吞掉的赋值。
        var effective = false;
        try { effective = storage.isLocalMode() === false; } catch (e3) { effective = false; }
        if (!pinnable || !effective) {
            // 这里不能只 warn 继续：`isLocalMode` 通常会委托 `Utils.isNwjs()`，
            // 求值期 isNwjs 为 true 就够让游戏切到本地文件存档了。停止维持模拟是唯一
            // 能保住「存档仍走 Web 存档」的选择。
            abortGating("StorageManager.isLocalMode 无法固定为 false");
            return;
        }
        pinned.storage = true;
    }

    // 先就地试一次：核心脚本在 `</head>` 时它们已经存在，不必白等一个轮询周期。
    // 顺序固定为「先存档模式、后 isNwjs」：pinIsNwjs 会等 pinned.storage，反过来会
    // 在同一个 tick 里先广播 isNwjs=true，让原生 isLocalMode 跟着变 true。
    // 各自包 try：读一个会抛错的 getter 不应该让整段 IIFE 中断（那样连哨兵都不装）。
    if (gatingEnabled) {
        try { pinLocalMode(); } catch (ePinStorage) {}
        try { pinIsNwjs(); } catch (ePinUtils) {}

        // 就地尝试期间可能已经 fail-closed（例如 isLocalMode 钉不住）：那时不要再装轮询，
        // 否则这枚 8ms 定时器永远不会回收（`pinned.storage` 永远是 false，兜底又已退出）。
        if (gatingEnabled) {
            pinTimer = setInterval(function () {
                try {
                    pinLocalMode();
                    pinIsNwjs();
                    if (pinned.utils && pinned.storage) clearInterval(pinTimer);
                } catch (e) {}
            }, 8);
            // 极端情况（核心未加载/命名不同/文档永不触发 load）：不要让桌面信号常驻。
            setTimeout(function () {
                if (!gatingEnabled) return;
                // 60s 还没等到 load 说明求值期窗口无法按预期关闭，这里主动收口：
                // 否则 isNwjs 会一直回答 true，运行期插件照样能走进桌面分支。
                booted = true;
                try { pinLocalMode(); } catch (e) {}
                try { pinIsNwjs(); } catch (e) {}
                try { clearInterval(pinTimer); } catch (e) {}
                if (!pinned.utils) {
                    var value = "n/a";
                    try {
                        value = (window.Utils && window.Utils.isNwjs) ? String(window.Utils.isNwjs()) : "no-utils";
                    } catch (e2) {
                        value = "throw";
                    }
                    warn("Utils.isNwjs 未能门控（load " + (loadSeen ? "已过" : "未到达") +
                        "，当前值 " + value + "）");
                }
                if (gatingEnabled && !pinned.storage) {
                    warn("StorageManager 未就绪（load " + (loadSeen ? "已过" : "未到达") + "），存档模式未门控");
                }
            }, 60000);
        }
    }

    // ---------------------------------------------------------------------
    // 4. 恢复点：window load（插件已全部求值、Scene_Boot 尚未 run）
    // ---------------------------------------------------------------------
    window.addEventListener("load", function () {
        var gatedBeforeLoad = pinned.utils || assigned.utils;
        loadSeen = true;
        booted = true;
        try { pinLocalMode(); } catch (e0) {}
        try { pinIsNwjs(); } catch (e1) {}
        if (gatingEnabled && !gatedBeforeLoad) {
            // 求值期没能把握手方法门控住：多半是核心/插件装载顺序与预期不同，
            // 这一条 warn 是「开关看起来打开了但门槛没生效」的唯一线索。
            // 注意：插件晚于 load 才求值属于另一条已知边界，这里不会另报。
            warn("load 前未能门控 Utils.isNwjs（插件可能早于核心装载）：本次会话的门槛可能未生效，请检查注入顺序");
        }
        if (gatingEnabled && !pinned.storage) {
            // 存档模式没钉住：门控按设计不会广播（pinIsNwjs 等 pinned.storage），
            // 这里留痕，避免「开关打开了却什么都没发生」无处可查。
            warn("load 时 StorageManager 仍未就绪，存档模式未门控：本次会话不会进入求值期桌面模拟");
        }
        var isNwjs = "n/a";
        try { if (window.Utils && window.Utils.isNwjs) isNwjs = String(window.Utils.isNwjs()); } catch (e) {}
        logOnce("boot window handled (Utils.isNwjs() -> " + isNwjs + ")");
    });
    // 页面销毁（换页/重载/进 bfcache）同样收口：不依赖 load 一定到达。
    window.addEventListener("pagehide", function () {
        booted = true;
        // 顺序与就地尝试/load 保持一致：先存档模式、后 isNwjs（booted 已置，取值不受影响，
        // 但统一顺序能避免后续改动误把「先广播 true」的路径带进来）。
        try { pinLocalMode(); } catch (e0) {}
        try { pinIsNwjs(); } catch (e1) {}
        try { clearInterval(pinTimer); } catch (e) {}
    });

    if (hostAppId) logOnce("enabled appId=" + hostAppId);
    // 完整性哨兵读这个标记：只有 require 拦截真正装上，本层才算就绪
    // （base 垫片只到一半时不置它，让首页哨兵报出「半套配置」）。
    if (requireWrapped) window.__tyranorSteamCompatReady = true;
})();
