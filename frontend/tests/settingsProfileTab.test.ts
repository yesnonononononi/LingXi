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

test('PT-1 设置 tab 白名单包含 profile，且规范化后不会被回落成 general', () => {
  assert.ok(SETTINGS_TABS.includes('profile'), 'profile 必须在白名单里，否则 activeTab 会被 normalize 掉');
  assert.equal(normalizeSettingsTab('profile'), 'profile');
  assert.equal(normalizeSettingsTab('Profile'), 'profile', '深链传大写也要认');
  assert.equal(normalizeSettingsTab('nope'), 'general', '非法值仍回落 general');
});

test('PT-2 用户资料已收敛至个性设置子页签，SettingsModal 深链 profile 自动路由至 personalization', () => {
  const modal = stripComments(read('src/views/settings/SettingsModal.vue'));
  assert.doesNotMatch(modal, /data-settings-tab="profile"/, 'profile 不再作为顶级导航项独立存在');
  assert.doesNotMatch(modal, /<ProfileTab\b/, 'ProfileTab 不再由 SettingsModal 顶级分支直接渲染');
  assert.match(modal, /normalized === 'profile' \? 'personalization' : normalized/, '深链 profile 必须自动路由至 personalization');
  assert.match(modal, /resolvePersonalizationSection/, '深链 profile 必须把初始子页签切到 profile');

  const personalization = stripComments(read('src/views/settings/tabs/PersonalizationTab.vue'));
  assert.match(personalization, /\{\s*key:\s*'profile',\s*label:\s*copy\.value\.tabProfile\s*\}/, '个性设置子分栏列表必须包含 profile');
  assert.match(personalization, /:data-testid="`personalization-section-\$\{tab\.key\}`"/, '个性设置必须为子分栏按钮渲染稳定的 testid');
  assert.match(
    personalization,
    /activeSection === 'profile'[^]*?<SlotOutlet\b[^>]*?name="settings\.tab\.profile"[^>]*?>[^]*?<ProfileTab\b/,
    'ProfileTab 必须被 activeSection === profile 的 SlotOutlet 包住',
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
  assert.match(profile, /@click="reload\(true\)"/, '刷新按钮必须调用 reload(true) 强制跳过缓存');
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
  assert.match(panel, /resolveHeatmapThresholds\(\[\.\.\.values\.value\.values\(\)\]\)/,
    '阈值必须由当前档位取值重算，否则每周/累计档的分档失效');
  assert.doesNotMatch(panel, /resolveHeatmapThresholds\(\s*\(props\.series\?\.days/,
    '阈值不得直接取单日用量：那会让高档位失去深浅层次');

  // 三档读同一份每日数据：切换是纯前端重算，不许把档位塞进请求参数。
  assert.doesNotMatch(panel, /fetchSeries\(|granularity[^\n]*reload\(/,
    '切换档位不得触发取数：同一份数据的不同读法不该走网络');
  assert.match(panel, /data-role="activity-granularity"/, '分段控件必须带稳定的 data-role，视觉基线与测试都要用它定位');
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
