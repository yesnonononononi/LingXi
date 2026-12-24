/**
 * 「用户资料」tab 与活动热力图复用的契约守卫。
 *
 * <p>这一组断言防的不是「今天写错了」，是「明天被人抄一遍」：
 * 热力图现在有两个入口（设置 tab + 独立页面），任何一边另起炉灶写一份取数或日期排布，
 * 都会让口径改动只落到其中一处，而界面上看不出任何异常。</p>
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {normalizeSettingsTab, SETTINGS_TABS} from '../src/utils/enum';
import {messages} from '../src/i18n/messages';

const read = (rel: string): string =>
  readFileSync(resolve(process.cwd(), rel), 'utf8');

const stripComments = (source: string): string =>
  source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/<!--[\s\S]*?-->/g, '');

test('PT-1 原顶级 profile 设置页已从 SETTINGS_TABS 清理，不再保留独立入口', () => {
  assert.ok(!SETTINGS_TABS.includes('profile' as never), '顶级 SETTINGS_TABS 不应再包含已收敛的 profile');
  assert.equal(normalizeSettingsTab('profile'), 'general', '旧 profile 键回落到默认 general');
  assert.equal(normalizeSettingsTab('nope'), 'general', '非法值仍回落 general');
});

test('PT-2 用户资料收敛到个性设置子页签，原顶级导航、跳转垫片与独立槽位已清理', () => {
  const modal = stripComments(read('src/views/settings/SettingsModal.vue'));
  assert.doesNotMatch(modal, /data-settings-tab="profile"/, 'profile 不再作为顶级导航项存在');
  assert.doesNotMatch(modal, /<ProfileTab\b/, 'ProfileTab 不再由 SettingsModal 直接渲染');
  assert.doesNotMatch(modal, /'profile'/, 'SettingsModal 不再保留旧 profile 跳转兼容');

  const slots = stripComments(read('src/extensions/points/settingsAndModelSlots.ts'));
  assert.doesNotMatch(slots, /'settings\.tab\.profile'/, '已移除废弃的 settings.tab.profile 槽位声明');

  const personalization = stripComments(read('src/views/settings/tabs/PersonalizationTab.vue'));
  assert.match(personalization, /\{\s*key:\s*'profile',\s*label:\s*copy\.value\.tabProfile\s*\}/, '个性设置子分栏列表必须包含 profile');
  assert.match(personalization, /:data-testid="`personalization-section-\$\{tab\.key\}`"/, '个性设置必须为子分栏按钮渲染稳定的 testid');
  assert.match(
    personalization,
    /activeSection === 'profile'[^]*?<ProfileTab\b/,
    'ProfileTab 必须挂载在 activeSection === profile 分支下',
  );
  assert.equal((personalization.match(/<ProfileTab\b/g) ?? []).length, 1, 'ProfileTab 只允许一处渲染，避免同一页签双份');
});

test('PT-3 ProfileTab 经 useDailyTokenUsage 取数（ActivityView 已移除），不得各自复制取数/派生逻辑', () => {
  assert.throws(() => read('src/views/stats/ActivityView.vue'),
    '独立活动页 ActivityView.vue 应当已删除');

  const profile = stripComments(read('src/views/settings/tabs/ProfileTab.vue'));
  assert.match(profile, /useDailyTokenUsage\(/, 'ProfileTab 必须复用 useDailyTokenUsage');
  assert.doesNotMatch(profile, /fetchSeries\(/, 'ProfileTab 不得直接调 store.fetchSeries');
  assert.doesNotMatch(profile, /buildHeatmapLayout|buildDayUsageIndex|resolveHeatmapThresholds/,
    'ProfileTab 不得自己算日期排布/分档——那是纯函数层与 composable 的职责');
  assert.match(profile, /data-role="activity-refresh"/, 'Token 活动卡片右上角必须提供刷新按钮');
  assert.match(profile, /@click="reload(AllStats)?\(true\)"/, '刷新按钮必须强制跳过缓存（reload / reloadAllStats 的 force 位）');
  assert.match(profile, /data-role="activity-refresh"[\s\S]*?<svg\b/, '刷新按钮必须使用 SVG 图标');
});

test('PT-4 面板组件只呈现、不取数：视觉基线才能喂固定数据不等网络', () => {
  const panel = stripComments(read('src/components/stats/ActivityHeatmapPanel.vue'));
  assert.doesNotMatch(panel, /useDailyTokenUsageStore|fetchSeries|DailyTokenUsageAPI/,
    '面板一旦自己取数，基线场景就得等网络，截图会飘');
  assert.match(panel, /data-role="activity-heatmap-panel"/);
});

test('PT-5 没有年份导航：窗口固定今年，不该留一个只有唯一取值的控件', () => {
  assert.throws(() => read('src/components/stats/HeatmapYearNav.vue'),
    '年份导航组件应当已删除：没有可选年份时它只是个占位的按钮组');

  const panel = stripComments(read('src/components/stats/ActivityHeatmapPanel.vue'));
  assert.doesNotMatch(panel, /HeatmapYearNav|select-year|:years=/, '面板不得再接收年份列表或抛出选年事件');

  // 口径唯一 ⇒ 也不需要「口径切换/口径标签」。留着它就是给下一个人一个「这里能换口径」的错觉。
  assert.doesNotMatch(panel, /metricUserMessage|ActivityMetric/);
});

test('PT-6 聚合档位：阈值必须跟着当前档位取值走，切换档位不许新增请求', () => {
  const panel = stripComments(read('src/components/stats/ActivityHeatmapPanel.vue'));

  // 分档依据必须是 values（当前档位的取值），不能是 series.days 的原始单日用量：
  // 每周/累计的量级比单日大一个数量级，沿用单日阈值会把整张图涂成清一色最深档。
  assert.match(panel, /resolveHeatmapThresholds\(\s*resolveThresholdSamples\(granularity\.value, layout\.value, values\.value\)/,
    '阈值必须由当前档位取值重算（并按列取样），否则每周/累计档的分档失效');
  assert.doesNotMatch(panel, /resolveHeatmapThresholds\(\s*\(props\.series\?\.days/,
    '阈值不得直接取单日用量：那会让高档位失去深浅层次');
  assert.doesNotMatch(panel, /resolveHeatmapThresholds\(\[\.\.\.values\.value\.values\(\)\]\)/,
    '每周/累计档直接敏整张图的值会把同一列的 7 格算成 7 个样本，提前触发分位数');

  // 三档读同一份每日数据：切换是纯前端重算，不许把档位塞进请求参数。
  assert.doesNotMatch(panel, /fetchSeries\(|granularity[^\n]*reload\(/,
    '切换档位不得触发取数：同一份数据的不同读法不该走网络');
  assert.match(panel, /data-role="activity-granularity"/, '分段控件必须带稳定的 data-role，视觉基线与测试都要用它定位');
});

test('PT-8 资料迁移只保留一处实现：用户资料页只跳转，不再自带配置包导入/导出', () => {
  assert.throws(() => read('src/components/stats/ProfileArchiveModal.vue'),
    '配置包迁移弹窗已删：唯一实现在「数据管理 → 资料迁移」');

  const profile = stripComments(read('src/views/settings/tabs/ProfileTab.vue'));
  assert.doesNotMatch(profile, /ProfileArchiveModal|ProfileAPI/, 'ProfileTab 不得再自带导入/导出实现');
  assert.match(profile, /data-role="open-profile-transfer"[\s\S]*?emit\('openTransfer'\)/,
    '配置包那一行只能有一个跳转入口');

  const personalization = stripComments(read('src/views/settings/tabs/PersonalizationTab.vue'));
  assert.match(personalization, /<ProfileTab @open-transfer="emit\('openTransfer'\)"/,
    '个性设置必须把 openTransfer 向上转交');

  const modal = stripComments(read('src/views/settings/SettingsModal.vue'));
  assert.match(modal, /@open-transfer="openSection\('data', 'transfer'\)"/,
    '设置页必须把跳转落到 数据管理 → 资料迁移');
  assert.match(modal, /function openSection\(tabKey: string, section\?: string\)/,
    '跳转要同时改页签与分栏，否则落不到二级分栏');
});

test('PT-7 设置卡片的标题改叫「Token 活动」，且不重复报总数', () => {
  // 卡片标题：用户的原话是「这两行字改成 token活动」——标题留着，下面那行总数删掉。
  assert.equal(messages['zh-CN'].settings.profile.activityTitle, 'Token 活动');
  assert.equal(messages['en-US'].settings.profile.activityTitle, 'Token activity');

  const profile = stripComments(read('src/views/settings/tabs/ProfileTab.vue'));
  assert.match(profile, /:show-summary="false"/,
    '设置卡片上方已有「累计用量」条，面板再报一次总量等于让用户挑一个信');

  // 开关必须真的存在，不能只传了个没人读的 prop。
  const panel = stripComments(read('src/components/stats/ActivityHeatmapPanel.vue'));
  assert.match(panel, /v-if="showSummary"[\s\S]{0,200}?data-role="activity-summary"/,
    '面板必须在 showSummary 为 false 时整行不渲染，而不是渲染空串');
});
