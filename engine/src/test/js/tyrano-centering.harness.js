'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const hookPath = path.resolve(__dirname, '../../main/assets/__tyrano__.js');
const hook = fs.readFileSync(hookPath, 'utf8');

function checkLayout(name, expectedCentering, { changes, version = 450, modern = false } = {}) {
    const config = {
        projectID: 'kietasekai_mw',
        ScreenRatio: 'fix',
        ScreenCentering: 'false',
        useCamera: 'true',
        ...changes,
    };
    const camera = config.useCamera;
    const pendingLayouts = [];
    const layouts = [];
    function fit(width, height) {
        // 旧版在布局定时器执行时才读取配置。
        pendingLayouts.push(() => layouts.push({
            width,
            height,
            centering: this.tyrano.kag.config.ScreenCentering,
            camera: this.tyrano.kag.config.useCamera,
        }));
    }

    const base = { fitBaseSize: fit };
    if (modern) base._fitBaseSize = fit;
    vm.runInNewContext(hook, { tyrano: { base }, $: {}, setTimeout() {} }, { filename: hookPath });
    const playerBase = Object.create(base);
    playerBase.tyrano = { kag: { config, version } };
    const fitBaseSize = modern ? '_fitBaseSize' : 'fitBaseSize';
    playerBase[fitBaseSize](1280, 720);
    playerBase[fitBaseSize](1280, 720);
    pendingLayouts.forEach(applyLayout => applyLayout());

    const expected = { width: 1280, height: 720, centering: expectedCentering, camera };
    assert.deepEqual(layouts, [expected, expected], name);
    console.log(`  ok  ${name}`);
}

checkLayout('已验证的旧版游戏首次和重复布局均居中，保留相机', 'true');
checkLayout('其他游戏的相机布局保持原样', 'false', { changes: { projectID: 'another-game' } });
checkLayout('同一项目的其他版本不适用相机兼容', 'false', { version: 451 });
checkLayout('具备新版布局入口时不适用相机兼容', 'false', { modern: true });
checkLayout('vchat 保留原布局', 'false', { changes: { vchat: true } });
checkLayout('fit 拉伸模式保留原布局', 'false', { changes: { ScreenRatio: 'fit' } });
checkLayout('default 模式保留原布局', 'false', { changes: { ScreenRatio: 'default' } });
checkLayout('普通固定比例模式继续居中', 'true', {
    changes: { projectID: 'another-game', useCamera: 'false' },
    version: 520,
    modern: true,
});
