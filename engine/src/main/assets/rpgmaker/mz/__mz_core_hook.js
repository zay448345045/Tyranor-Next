// 追加到 js/rmmz_core.js 末尾（由 RpgMakerLocalHttpServer 的 scriptAppends 拼接）。
// 求值时刻：main.js 动态插入本脚本时——此刻 Graphics / WebAudio 已由本文件上方定义。
(function () {
    "use strict";

    var cfg = window.__tyranorRpg || {};

    // MZ 的 Graphics._stretchHeight 在移动端返回 clientHeight * 0.9（给浏览器顶栏
    // 留白），WebView 全屏宿主下会留一圈黑边。铺满与 _defaultStretchMode 是两件事：
    // 这里只改高度来源，不动 _defaultStretchMode（否则会与铺满目标冲突）。
    if (window.Graphics && typeof Graphics._stretchHeight === "function") {
        Graphics._stretchHeight = function () {
            return document.documentElement.clientHeight;
        };
    }

    // MZ 硬编码 audioFileExt() = ".ogg"，Html5Audio 整个删除，只剩 WebAudio 一路。
    // Android WebView 的 canPlayType('audio/ogg; codecs="vorbis"') 通常返回 "maybe"，
    // 于是 _shouldUseDecoder() 为 false → 走 decodeAudioData 整段解码：慢机上长 BGM
    // 要 20s+ 才出声，并发解码还会 EncodingError 或永不 settle。
    //
    // 钉成 true 走 js/libs/vorbisdecoder.js 的流式解码。**前置条件**：该库是游戏自带
    // 资产，被裁剪时必须退回原实现，否则 BGM 全哑。
    if (cfg.audioStreaming !== false &&
        typeof VorbisDecoder === "function" &&
        window.WebAudio && typeof WebAudio.prototype._shouldUseDecoder === "function"
    ) {
        WebAudio.prototype._shouldUseDecoder = function () {
            return true;
        };
    }

    // ───────────────────────── 超出 GPU 纹理上限的图降采样 ─────────────────────────
    //
    // 真机症状：`WebGL: INVALID_VALUE: texImage2D: width or height out of range`，
    // 该图整张不上传，表现为「部分画面不显示」。实测样本（まもの博物館）542 张图里
    // 156 张宽 > 4096、130 张 > 8192，最大 15400x1000——MZ 的立绘把整段动画压成
    // 一张长条图，宽度很容易越过 GL_MAX_TEXTURE_SIZE。
    //
    // 做法：在 Bitmap 把 source 交给 PIXI 之前，按 `maxSize / 长边` 等比缩到上限内，
    // 缩放比记在 Bitmap 上（`_tyranorTextureScale`），帧坐标在采样前折算。
    //
    // **三条必须守住的边界**（都是评审指出的真实陷阱）：
    //
    // 1. **可变画布不能复制成快照**。MZ 的 `Bitmap._createCanvas` 先建画布、立刻
    //    `_createBaseTexture(this._canvas)`，之后才 `drawImage` 往上画；`_ensureCanvas`
    //    同样是先建纹理后画。若这里复制一份，纹理就永远停在空白副本上，后续
    //    `baseTexture.update()` 读的也不是原画布。所以**只对已加载完成的 Image
    //    降采样**，画布一律走原路径（画布通常就是屏幕尺寸，越不过上限）。
    //
    // 2. **不能把缩放写进 Sprite 的逻辑帧**。MZ 的 `Sprite._frame` 同时是逻辑尺寸
    //    （`Sprite.width/height` 读它）和被 `_refresh` 用来裁剪的区域。把缩小后的值
    //    写进 `_frame` 会让精灵显示尺寸一起变小。正确做法是 `_frame` 保持原值，
    //    在 `_refresh` **采样那一刻**临时折算。
    //
    // 3. **加载完成后的刷新也要折算**。`setFrame` 常在图片还没加载完时被调用（此时
    //    没有缩放比），`_onBitmapLoad` 随后直接 `_refresh()`，不经过 `setFrame`。
    //    因此折算点必须在 `_refresh`，而不是 `setFrame`。
    //
    // 只对**超过上限**的图动手：未超限的保持原样，不白丢清晰度。
    if (window.Bitmap && typeof Bitmap.prototype._createBaseTexture === "function") {
        var detectMaxTextureSize = function () {
            try {
                if (typeof window.__tyranorMaxTexture !== "number") {
                    var gl = null;
                    var probe = document.createElement("canvas");
                    gl = probe.getContext("webgl2") || probe.getContext("webgl") ||
                        probe.getContext("experimental-webgl");
                    window.__tyranorMaxTexture = gl
                        ? (gl.getParameter(gl.MAX_TEXTURE_SIZE) || 4096)
                        : 4096;
                    var lose = gl && gl.getExtension("WEBGL_lose_context");
                    if (lose) lose.loseContext();
                }
            } catch (e) {
                window.__tyranorMaxTexture = window.__tyranorMaxTexture || 4096;
            }
            return window.__tyranorMaxTexture;
        };

        /** 已加载完成的图片才有稳定的像素尺寸；画布是变化的，不能复制。 */
        var isLoadedImage = function (source) {
            if (!source || typeof source !== "object") return false;
            // HTMLImageElement / ImageBitmap：有 complete 或 是 ImageBitmap 的构造名。
            // 画布有 getContext，一律排除。
            if (typeof source.getContext === "function") return false;
            if (typeof source.complete === "boolean") return source.complete !== false;
            var tag = Object.prototype.toString.call(source);
            return tag === "[object HTMLImageElement]" || tag === "[object ImageBitmap]";
        };

        var origCreateBaseTexture = Bitmap.prototype._createBaseTexture;
        Bitmap.prototype._createBaseTexture = function (source) {
            var maxSize = detectMaxTextureSize();
            var w = (source && (source.width || source.naturalWidth)) || 0;
            var h = (source && (source.height || source.naturalHeight)) || 0;
            var longest = Math.max(w, h);
            if (!w || !h || longest <= maxSize || !isLoadedImage(source)) {
                this._tyranorTextureScale = 1;
                return origCreateBaseTexture.call(this, source);
            }
            var scale = maxSize / longest;
            var targetW = Math.max(1, Math.floor(w * scale));
            var targetH = Math.max(1, Math.floor(h * scale));
            var canvas = document.createElement("canvas");
            canvas.width = targetW;
            canvas.height = targetH;
            var ctx = canvas.getContext("2d");
            if (!ctx) {
                this._tyranorTextureScale = 1;
                return origCreateBaseTexture.call(this, source);
            }
            ctx.imageSmoothingEnabled = true;
            if ("imageSmoothingQuality" in ctx) ctx.imageSmoothingQuality = "high";
            try {
                ctx.drawImage(source, 0, 0, targetW, targetH);
            } catch (e) {
                this._tyranorTextureScale = 1;
                return origCreateBaseTexture.call(this, source);
            }
            this._tyranorTextureScale = scale;
            return origCreateBaseTexture.call(this, canvas);
        };

        /**
         * 在 `_refresh` 采样那一刻把逻辑帧折算成纹理坐标。
         *
         * 折算完立刻还原 `_frame`（`_refresh` 只读它），所以 `Sprite.width/height`、
         * 动画帧坐标与碰撞判定都还是原图尺寸。向下取整是必须的：纹理尺寸是
         * `floor(w*scale)`，帧宽若四舍五入会在 15400x1000 → 4096x265 上算出 266，
         * PIXI 立刻抛 `frame does not fit inside the base Texture dimensions`。
         */
        var patchRefresh = function (ctor) {
            if (!ctor || !ctor.prototype || typeof ctor.prototype._refresh !== "function") return;
            var orig = ctor.prototype._refresh;
            if (orig.__tyranorRefreshScaled) return;
            var patched = function () {
                var bitmap = this._bitmap;
                var scale = (bitmap && bitmap._tyranorTextureScale) || 1;
                if (scale === 1 || !this._frame) return orig.call(this);
                var frame = this._frame;
                var ox = frame.x;
                var oy = frame.y;
                var ow = frame.width;
                var oh = frame.height;
                frame.x = Math.floor(ox * scale);
                frame.y = Math.floor(oy * scale);
                frame.width = Math.max(1, Math.floor(ow * scale));
                frame.height = Math.max(1, Math.floor(oh * scale));
                try {
                    return orig.call(this);
                } finally {
                    frame.x = ox;
                    frame.y = oy;
                    frame.width = ow;
                    frame.height = oh;
                }
            };
            patched.__tyranorRefreshScaled = true;
            ctor.prototype._refresh = patched;
        };
        patchRefresh(window.Sprite);
        patchRefresh(window.TilingSprite);
    }
})();