// 追加到 js/rmmz_core.js 末尾（由 RpgMakerLocalHttpServer 的 scriptAppends 拼接）。
// 求值时刻：main.js 动态插入本脚本时——此刻 Graphics / WebAudio 已由本文件上方定义。
(function () {
    "use strict";

    var cfg = window.__tyranorRpg || {};

    // ───────────────────── 明文回退素材要能通过 MZ 的解密入口 ─────────────────────
    //
    // 混合加密工程里，补丁素材常常是**明文**（`img/a.png` 而不是 `img/a.png_`），
    // 而 MZ 在 `hasEncryptedImages` 为真时一律请求 `_` 后缀：
    //
    //   Bitmap._startDecrypting → xhr.open("GET", this._url + "_")
    //   Bitmap._onXhrLoad       → status < 400 就调 Utils.decryptArrayBuffer(response)
    //
    // 服务端的明文回退（磁盘同名文件 / asar 内明文条目）只是把明文 PNG 的字节
    // 用 200 返回；`decryptArrayBuffer` 先校验前 16 字节是不是 RPGMV 头，不是就
    // `throw new Error("Decryption error")`。异常发生在 onload 回调里，`_image.src`
    // 永远不被赋值 —— 图片加载失败，而且**日志里只有一条 Decryption error**，
    // 看起来像素材损坏，很容易误判。
    //
    // 因此在这里识别「这不是加密素材、是明文」，原样返回、走正常的 Image 解码。
    // **真正的加密素材路径不变**：头对得上时仍走原本的 XOR 解密。
    if (window.Utils && typeof Utils.decryptArrayBuffer === "function" &&
        !Utils.decryptArrayBuffer.__tyranorPlainPassThrough
    ) {
        // 已知容器/图片/音频的魔数：命中即认定是明文素材
        var looksLikePlainMedia = function (source) {
            if (!source || source.byteLength < 4) return false;
            var b = new Uint8Array(source, 0, Math.min(source.byteLength, 12));
            // PNG  89 50 4E 47      JPEG FF D8 FF
            if (b[0] === 0x89 && b[1] === 0x50 && b[2] === 0x4e && b[3] === 0x47) return true;
            if (b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) return true;
            // WebP "RIFF"…"WEBP"
            if (b[0] === 0x52 && b[1] === 0x49 && b[2] === 0x46 && b[3] === 0x46) return true;
            // OggS / ID3 / MPEG 帧同步
            if (b[0] === 0x4f && b[1] === 0x67 && b[2] === 0x67 && b[3] === 0x53) return true;
            if (b[0] === 0x49 && b[1] === 0x44 && b[2] === 0x33) return true;
            if (b[0] === 0xff && (b[1] & 0xe0) === 0xe0) return true;
            // BOM / 空白 + '<'：明文 SVG / XML
            if (b[0] === 0x3c) return true;
            return false;
        };
        var origDecrypt = Utils.decryptArrayBuffer;
        var patchedDecrypt = function (source) {
            if (looksLikePlainMedia(source)) return source;
            return origDecrypt.call(this, source);
        };
        patchedDecrypt.__tyranorPlainPassThrough = true;
        Utils.decryptArrayBuffer = patchedDecrypt;
    }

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
         * 三个必须同时守住的边界（都是评审逐轮指出的真实缺陷）：
         *
         * 1. **`_frame` 要还原成「原样」，不是「展开后」**。TilingSprite 的
         *    `width===0 && height===0` 是「用整张 bitmap」的约定（rmmz_core.js），
         *    而它会在 `bitmap` 被换掉后重新刷新、再次依赖这个零帧选新整图。
         *    若 `finally` 把展开后的尺寸写回去，零帧就永久丢失：换成更大的图时
         *    会沿用旧尺寸、只显示新图的一部分。
         *
         * 2. **`texture.orig` 必须换成独立矩形，不能原地改宽高**。PIXI 的 frame
         *    设置器 `this.orig = frame`（pixi.js）是**同一个对象引用**，而顶点计算
         *    与 `width = orig.width * scale.x` 读 `orig`。原地把 `orig.width` 改成
         *    逻辑尺寸会连带改掉采样矩形 `texture.frame`——采样范围超出缩小后的
         *    底图，平铺时读到越界像素。这里给 `orig` 换一个新矩形，只影响绘制几何。
         *
         * 3. **折算必须向下取整**：纹理尺寸是 `floor(w*scale)`，帧宽用 round 会在
         *    15400x1000 → 4096x265 上算出 266，PIXI 立刻抛
         *    `frame does not fit inside the base Texture dimensions`。
         */
        var patchRefresh = function (ctor, isTiling) {
            if (!ctor || !ctor.prototype || typeof ctor.prototype._refresh !== "function") return;
            var orig = ctor.prototype._refresh;
            if (orig.__tyranorRefreshScaled) return;
            var patched = function () {
                var bitmap = this._bitmap;
                var scale = (bitmap && bitmap._tyranorTextureScale) || 1;
                if (scale === 1 || !this._frame) return orig.call(this);
                var frame = this._frame;
                // 默认整图帧只在**本次采样**里展开，原始零值原样留到 finally 还原
                var useWholeBitmap = isTiling && frame.width === 0 && frame.height === 0;
                var ox = frame.x;
                var oy = frame.y;
                var ow = frame.width;
                var oh = frame.height;
                var sampleW = useWholeBitmap ? (bitmap ? bitmap.width : 0) : ow;
                var sampleH = useWholeBitmap ? (bitmap ? bitmap.height : 0) : oh;
                frame.x = Math.floor(ox * scale);
                frame.y = Math.floor(oy * scale);
                frame.width = Math.max(1, Math.floor(sampleW * scale));
                frame.height = Math.max(1, Math.floor(sampleH * scale));
                var tex = this.texture;
                var prevOrig = tex ? tex.orig : null;
                var prevOrigW = prevOrig ? prevOrig.width : 0;
                var prevOrigH = prevOrig ? prevOrig.height : 0;
                try {
                    return orig.call(this);
                } finally {
                    // 还原成进来时的原值（零帧仍是零帧）
                    frame.x = ox;
                    frame.y = oy;
                    frame.width = ow;
                    frame.height = oh;
                    // ── 绘制几何必须等于「被裁剪后的采样区域」换算回逻辑尺寸 ──
                    //
                    // 原版 `_refresh` 会把越界帧裁到 baseTexture 内（realX/realW 一套
                    // clamp），所以原生 `texture.orig` 拿到的是**裁剪后**的尺寸。
                    // 降采样后同样要遵循这个语义：8192x1024 缩成 4096x512 时，
                    // setFrame(8000,0,1000,100) 只剩 96 纹理像素可采（=192 逻辑像素）；
                    // 若把 orig 设成未裁剪的 1000，这 192 像素会被拉伸成 1000，画面变形。
                    //
                    // **在逻辑空间做同一套 clamp，不要用 sampled/scale 反推**：
                    // 纹理尺寸是 floor(w*scale)，除法会把取整误差放大
                    // （1000 → floor 266 → 266/0.2662 = 996.34）。
                    var logicalW = bitmap ? bitmap.width : prevOrigW;
                    var logicalH = bitmap ? bitmap.height : prevOrigH;
                    var geoW;
                    var geoH;
                    if (useWholeBitmap) {
                        geoW = logicalW;
                        geoH = logicalH;
                    } else {
                        var lgX = Math.min(Math.max(ox, 0), logicalW);
                        var lgY = Math.min(Math.max(oy, 0), logicalH);
                        geoW = Math.min(Math.max(ow - (lgX - ox), 0), logicalW - lgX);
                        geoH = Math.min(Math.max(oh - (lgY - oy), 0), logicalH - lgY);
                        // 完全落在图内时上式的 clamp 不改变 ow/oh（显示尺寸不变）；
                        // 万一算成 0（帧整体在图外），退回原值以免 orig 退化成 0
                        if (!(geoW > 0)) geoW = ow > 0 ? ow : prevOrigW;
                        if (!(geoH > 0)) geoH = oh > 0 ? oh : prevOrigH;
                    }
                    if (tex && geoW > 0 && geoH > 0) {
                        if (typeof Rectangle === "function") {
                            tex.orig = new Rectangle(0, 0, geoW, geoH);
                        } else if (prevOrig && tex.orig === prevOrig) {
                            // 拿不到 Rectangle 构造器时的退路：至少别和采样矩形共用一个对象
                            tex.orig = { x: 0, y: 0, width: geoW, height: geoH };
                        }
                    }
                }
            };
            patched.__tyranorRefreshScaled = true;
            ctor.prototype._refresh = patched;
        };
        patchRefresh(window.Sprite, false);
        patchRefresh(window.TilingSprite, true);
    }
})();