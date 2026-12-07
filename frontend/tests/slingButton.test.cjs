const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

test('SlingButton 组件源文件存在且包含完整的弹弓力学与粒子动画', () => {
  const componentPath = path.resolve(__dirname, '../src/components/common/SlingButton.vue');
  assert.equal(fs.existsSync(componentPath), true, '未找到 SlingButton.vue 文件');

  const source = fs.readFileSync(componentPath, 'utf8');

  // 必须包含核心依赖与类型
  assert.match(source, /from '@hugeicons\/core-free-icons'/, '缺少 Hugeicons 图标导入');
  assert.match(source, /from '@hugeicons\/vue'/, '缺少 HugeiconsVue 导入');
  assert.match(source, /from 'motion-v'/, '缺少 motion-v 动画库导入');
  assert.match(source, /export type SlingAxis/, '缺少 SlingAxis 类型导出');
  assert.match(source, /export interface SlingButtonProps/, '缺少 SlingButtonProps 接口导出');

  // 必须具备弹弓力学与粒子发射核心算法
  assert.match(source, /const rubberband\s*=/, '缺少阻尼橡皮筋算法');
  assert.match(source, /const launchDot\s*=/, '缺少粒子发射逻辑');
  assert.match(source, /const paint\s*=/, '缺少手势跟随连线与弧度绘制');
  assert.match(source, /useReducedMotion\(\)/, '必须支持系统减弱动态效果');
});

test('ChatInputSendButton 只用颜色令牌：发送/暂停按钮均走黑白强调色令牌，禁止退回字面色阶或危险色', () => {
  const sendButtonPath = path.resolve(__dirname, '../src/components/chat/ChatInputSendButton.vue');
  assert.equal(fs.existsSync(sendButtonPath), true, '未找到 ChatInputSendButton.vue 文件');
  const source = fs.readFileSync(sendButtonPath, 'utf8');

  // 1. 去除弹弓与图标变形动画，采用标准按钮
  assert.doesNotMatch(source, /import SlingButton/, '已去除按钮动画，不应再导入 SlingButton');
  assert.doesNotMatch(source, /import MorphingSendIcon/, '已去除图标变形动画，不应再导入 MorphingSendIcon');
  assert.match(source, /<button[\s\S]*?data-slot="send-button"/, '未保留 data-slot="send-button" 插槽标识');

  // 2. 发送状态：强调色底 + on-accent 前景（原为 bg-blue-600 / text-white）
  assert.match(source, /props\.armed[\s\S]{0,200}?bg-lx-accent\b/, '发送就绪状态必须用强调令牌做底');
  assert.match(source, /text-lx-on-accent/, '发送状态前景必须用 on-accent 令牌，不得写死白色');
  assert.match(source, /<path d="M5 12h14" \/>\s*<path d="m13 6 6 6-6 6" \/>/, '发送状态必须保留向右箭头');
  assert.doesNotMatch(source, /class="[^"]*text-lx-primary[^"]*"/,
    '箭头不得再覆盖父级 on-accent 前景：深色主题下会变成深色图标压在强调色底上');

  // 3. 取消状态：黑白强调色描边 + 柔和强调底 + 向内阴影 + 实心方块
  assert.match(source, /border-lx-accent/, '取消状态必须具备黑白强调色描边');
  assert.match(source, /bg-lx-accent-soft/, '取消状态必须使用强调色柔和底色');
  assert.match(source, /shadow-\[inset_0_1px_4px_color-mix\(in_oklab,var\(--lx-accent\)[^\]]*\]/,
    '取消状态必须具备向内阴影，且阴影色取自强调色令牌（in oklab 混合中性色）');
  assert.match(source, /w-2\.5 h-2\.5 rounded-\[2px\] bg-lx-accent\b/, '取消状态的小方块必须是黑白强调色令牌');
  assert.doesNotMatch(source, /lx-danger/, '暂停按钮已切换为黑白色风格，不得再使用危险色令牌');

  // 4. 令牌之外的色值一律不许出现：写死色阶等于主题包覆盖不到
  assert.doesNotMatch(source, /#[0-9a-fA-F]{3,8}\b/, '不得出现裸 hex 色值');
  assert.doesNotMatch(source, /\b(bg|text|border)-(blue|red|emerald|amber|zinc|slate)-\d{2,3}/, '不得出现字面色阶类');

  // 5. 交互与状态绑定：禁用与发送/停止事件
  assert.match(source, /:disabled="!(?:props\.)?armed"/, '未绑定 disabled 属性到 armed 状态');
  assert.match(source, /@click="(?:props\.)?onSend"/, '未绑定 click 事件到 onSend 回调');
});
