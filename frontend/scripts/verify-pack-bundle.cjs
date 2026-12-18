const path = require('node:path');
const fs = require('node:fs');

/**
 * 打包前校验：确认本次后端构建产物与随包 Python 已经落盘。
 * app:builder:quick 这类跳过 staging 的入口靠它挡住「打出缺后端的安装包」。
 */
module.exports = async function verifyPackBundle(context) {
  const root = context.packager.projectDir;
  if (!fs.existsSync(path.join(root, 'build/backend/app.jar'))) throw new Error('缺少本次后端构建产物');
  if (!fs.existsSync(path.join(root, 'build/python/python.exe'))) {
    throw new Error('缺少随包 Python 运行产物，先执行 npm run python:runtime');
  }
};
