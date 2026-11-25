import test from 'node:test';
import assert from 'node:assert/strict';
import {
  normalizeThemePreference,
  resolveTheme,
  toRenderTheme,
} from '../src/composables/themePreference';

/**
 * 「跟随系统」最容易错的两处都在这里：偏好怎么归一化，以及偏好怎么折算成实际明暗。
 * 折算一旦退化成「点一次跟随一次」，UI 上看不出区别，只有系统切换明暗时才暴露。
 */

test('没存过或存了脏值都按跟随系统处理', () => {
  assert.equal(normalizeThemePreference(null), 'system');
  assert.equal(normalizeThemePreference(undefined), 'system');
  assert.equal(normalizeThemePreference(''), 'system');
  assert.equal(normalizeThemePreference('auto'), 'system');
  assert.equal(normalizeThemePreference('dark'), 'dark');
  assert.equal(normalizeThemePreference('light'), 'light');
  assert.equal(normalizeThemePreference('system'), 'system');
});

test('跟随系统时由系统明暗决定，显式偏好不受系统明暗影响', () => {
  assert.equal(resolveTheme('system', true), 'dark');
  assert.equal(resolveTheme('system', false), 'light');
  // 系统是暗色也不能把用户选的浅色带跑
  assert.equal(resolveTheme('light', true), 'light');
  assert.equal(resolveTheme('dark', false), 'dark');
});

test('落库值取此刻实际生效的明暗，后端不出现 SYSTEM', () => {
  assert.equal(toRenderTheme('system', true), 'DARK');
  assert.equal(toRenderTheme('system', false), 'LIGHT');
  assert.equal(toRenderTheme('light', true), 'LIGHT');
  assert.equal(toRenderTheme('dark', false), 'DARK');
});
