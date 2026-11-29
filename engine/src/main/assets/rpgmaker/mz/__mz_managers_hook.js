// 追加到 js/rmmz_managers.js 末尾（由 RpgMakerLocalHttpServer 的 scriptAppends 拼接）。
//
// 存档方式**不动**：引擎侧继续存明文 JSON 走 saveDataManager 桥。与 PC/JoiPlay 的
// 标准格式（zlib 容器 deflate 流）之间的转码放在转换层（RpgSaveFormat.encodeMzPayload /
// decodeMzPayload），只在导出/导入那一刻发生——见 docs/RPGMaker-MZ-移植实施方案.md 阶段 B。
(function () {
    "use strict";

    if (!window.saveDataManager) return;

    StorageManager.saveObject = function (saveName, object) {
        return this.objectToJson(object)
            .then(function (json) {
                // 桥用返回值表示成败（不抛异常）：写盘失败时返回 false。
                // 直接兑现会让 MZ 把「没写进去」当成保存成功——玩家看到保存完成、
                // 磁盘上还是旧档。与同文件的 loadObject 保持一致：失败走 reject。
                var ok = window.saveDataManager.Save(saveName, json);
                if (ok === false) {
                    return Promise.reject(new Error("Savefile write failed: " + saveName));
                }
                return ok;
            });
    };

    StorageManager.loadObject = function (saveName) {
        return new Promise(function (resolve, reject) {
            var data = window.saveDataManager.Load(saveName);
            if (data) {
                resolve(data);
            } else {
                reject(new Error("Savefile not found"));
            }
        }).then(function (json) {
            return StorageManager.jsonToObject(json);
        });
    };

    StorageManager.exists = function (saveName) {
        return window.saveDataManager.Exists(saveName);
    };

    // MZ 原实现走 window.top.document.hasFocus()；WebView 里恒为 true，钉死避免 iframe 边界差异。
    if (window.SceneManager) {
        SceneManager.isGameActive = function () {
            return true;
        };
    }
})();
