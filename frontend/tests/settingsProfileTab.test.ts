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
import {SETTINGS_TABS, normalizeSettingsTab} from '../src/utils/enum';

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

test('PT-2 设置弹窗为 profile 渲染 ProfileTab，并提供了导航按钮', () => {
  const modal = stripComments(read('src/views/settings/SettingsModal.vue'));
  assert.match(modal, /data-settings-tab="profile"/, 'profile 必须有导航按钮，否则 tab 进不去');
  assert.match(modal, /activeTab === 'profile'/, '内容区必须有 profile 分支');
  assert.match(modal, /<ProfileTab[\s\S]*?activeTab === 'profile'/, 'ProfileTab 必须挂在 activeTab === profile 上');
});

test('PT-3 两个入口都经 useActivityYear 取数，不得各自复制取数/派生逻辑', () => {
  const profile = stripComments(read('src/views/settings/tabs/ProfileTab.vue'));
  const page = stripComments(read('src/views/stats/ActivityView.vue'));

  for (const [name, source] of [['ProfileTab', profile], ['ActivityView', page]] as const) {
    assert.match(source, /useActivityYear\(/, `${name} 必须复用 useActivityYear`);
    assert.doesNotMatch(source, /fetchYear\(/, `${name} 不得直接调 store.fetchYear`);
    assert.doesNotMatch(source, /buildHeatmapLayout|buildDayCountIndex|resolveHeatmapThresholds/,
      `${name} 不得自己算日期排布/分档——那是纯函数层与 composable 的职责`);
  }
});

test('PT-4 面板组件只呈现、不取数：视觉基线才能喂固定数据不等网络', () => {
  const panel = stripComments(read('src/components/stats/ActivityHeatmapPanel.vue'));
  assert.doesNotMatch(panel, /useActivityStatsStore|fetchYear|ActivityStatsAPI/,
    '面板一旦自己取数，基线场景就得等网络，截图会飘');
  assert.match(panel, /data-role="activity-heatmap-panel"/);
});

test('PT-5 年份导航支持横排：紧凑版式没有竖排导航那 60px 宽度', () => {
  const nav = stripComments(read('src/components/stats/HeatmapYearNav.vue'));
  assert.match(nav, /orientation/, '缺少 orientation 会让设置 tab 里的导航白吃一列宽度');
  assert.match(nav, /'horizontal'/);
  const panel = stripComments(read('src/components/stats/ActivityHeatmapPanel.vue'));
  assert.match(panel, /orientation="horizontal"/, '紧凑版式必须显式要求横排');
});
