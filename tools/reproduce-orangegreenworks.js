// 静态行为复现：不启动游戏，只验证 OrangeGreenworks.js 在三种宿主语义下的返回值。
// 运行：node tools/reproduce-orangegreenworks.js <游戏根目录>
//   游戏根目录也可用环境变量 EOTDT_GAME_DIR 给出；需要桌面版布局（含 js/plugins/OrangeGreenworks.js）。
//   本脚本只读取插件源码，不修改游戏文件；商业插件原文不入库，所以路径不写死在本文件里。
//   配套分析见 docs/EOTDT-Steam验证兼容性分析报告.md §8.1。
const fs = require("fs");
const path = require("path");
const vm = require("vm");

const gameDir = process.argv[2] || process.env.EOTDT_GAME_DIR;
if (!gameDir) {
  console.error("用法：node tools/reproduce-orangegreenworks.js <游戏根目录>（或设置 EOTDT_GAME_DIR）");
  process.exit(2);
}
const pluginPath = path.join(gameDir, "js", "plugins", "OrangeGreenworks.js");
const src = fs.readFileSync(pluginPath, "utf8");

function run(isNwjs, requireImpl) {
  const sandbox = {
    console: { log() {}, error() {}, warn() {} },
    Utils: { isNwjs: () => isNwjs },
    require: requireImpl,
  };
  sandbox.window = sandbox;
  sandbox.global = sandbox;
  vm.createContext(sandbox);
  vm.runInContext(src, sandbox, { filename: "OrangeGreenworks.js" });
  return sandbox.OrangeGreenworks.isSubscribedApp(2961460);
}

const fakeGreenworks = {
  initAPI: () => true,
  isSteamRunning: () => true,
  isSubscribedApp: () => true,
  getSteamId: () => ({ screenName: "JoiPlay" }),
  getCurrentUILanguage: () => "en",
  getCurrentGameLanguage: () => "en",
};

console.log("A. TynMV 语义（Utils.isNwjs=false，greenworks 初始化跳过） ->", run(false, () => { throw new Error("not called"); }));
console.log("B. 假设 isNwjs=true，但 require('./greenworks') 失败 ->", run(true, () => { throw new Error("MODULE_NOT_FOUND"); }));
console.log("C. JoiPlay 语义（isNwjs=true + 假 greenworks） ->", run(true, () => fakeGreenworks));
