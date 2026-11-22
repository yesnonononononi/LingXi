import assert from 'node:assert/strict';
import {test} from 'node:test';
import {
  ThemeApplier,
  ThemeService,
  bindThemeApplier,
  type ThemeTargetDocument,
} from '../../src/extensions';

function createFakeDoc(): ThemeTargetDocument & {
  readonly classes: Set<string>;
  readonly props: Map<string, string>;
} {
  const classes = new Set<string>();
  const props = new Map<string, string>();
  const dataset: Record<string, string | undefined> = {};
  const style = {
    colorScheme: '',
    setProperty(name: string, value: string) {
      props.set(name, value);
    },
    removeProperty(name: string) {
      const prev = props.get(name) ?? '';
      props.delete(name);
      return prev;
    },
  };
  return {
    classes,
    props,
    documentElement: {
      classList: {
        toggle(token: string, force?: boolean) {
          const next = force ?? !classes.has(token);
          if (next) classes.add(token);
          else classes.delete(token);
          return next;
        },
      },
      dataset,
      style,
    },
    body: {
      classList: {
        toggle() {
          return true;
        },
      },
    },
  };
}

test('ThemeService 拒绝不可覆盖令牌、url() 与未授权 var() 注入', () => {
  const service = new ThemeService('dark');

  assert.throws(
    () =>
      service.register({
        id: 'bad-shape',
        label: 'Bad',
        variants: {dark: {'radius-md': '99px'}},
      }),
    /不允许的令牌：radius-md/,
  );

  assert.throws(
    () =>
      service.register({
        id: 'bad-url',
        label: 'BadUrl',
        variants: {dark: {'canvas': 'url(https://evil.test/x.png)'}},
      }),
    /url\(\)/,
  );

  assert.throws(
    () =>
      service.register({
        id: 'bad-var',
        label: 'BadVar',
        variants: {dark: {'accent': 'var(--evil-secret)'}},
      }),
    /未授权变量/,
  );

  // material 层允许白名单 var(--lx-blur-panel)
  const dispose = service.register({
    id: 'good-glass',
    label: 'Glass',
    variants: {
      dark: {'material-shell-backdrop': 'blur(var(--lx-blur-panel)) saturate(175%)'},
    },
  });
  service.selectTheme('good-glass');
  assert.equal(
    service.getSnapshot().overrides['material-shell-backdrop'],
    'blur(var(--lx-blur-panel)) saturate(175%)',
  );
  dispose();
  assert.equal(service.getSnapshot().activeThemeId, null);
});

test('ThemeService 单一活动主题不混叠，overrideTokens 强制成对明暗并按 seq 叠加', () => {
  const service = new ThemeService('dark');

  service.register({
    id: 'theme-a',
    label: 'A',
    variants: {
      dark: {'accent': '#111111', 'canvas': '#000001'},
      light: {'accent': '#aaaaaa'},
    },
  });
  service.register({
    id: 'theme-b',
    label: 'B',
    variants: {
      dark: {'surface': '#222222'},
    },
  });

  // 选中 theme-a，不会混入 theme-b 的 surface
  service.selectTheme('theme-a');
  assert.equal(service.getSnapshot().overrides['accent'], '#111111');
  assert.equal(service.getSnapshot().overrides['surface'], undefined);

  // overrideTokens 必须成对提供 light/dark
  assert.throws(
    () => service.overrideTokens('wallpaper', {
      'canvas-scrim': {light: 'rgba(255,255,255,0.4)'} as unknown as {light: string; dark: string},
    }),
    /必须同时提供 light 与 dark/,
  );

  const disposeLayer = service.overrideTokens('wallpaper', {
    'canvas-scrim': {light: 'rgba(255,255,255,0.4)', dark: 'rgba(0,0,0,0.7)'},
  });
  assert.equal(service.getSnapshot().overrides['canvas-scrim'], 'rgba(0,0,0,0.7)');

  // 切换到亮色，主题与叠层同时切到 light 值
  service.setPreference('light');
  assert.equal(service.getSnapshot().overrides['accent'], '#aaaaaa');
  assert.equal(service.getSnapshot().overrides['canvas-scrim'], 'rgba(255,255,255,0.4)');

  // 卸载叠层恢复
  disposeLayer();
  assert.equal(service.getSnapshot().overrides['canvas-scrim'], undefined);
});

test('ThemeApplier 精确写入与剥离 --lx-* 内联变量，system 随系统明暗联动', () => {
  const service = new ThemeService('system', false);
  const doc = createFakeDoc();
  const unbind = bindThemeApplier(service, doc);

  assert.equal(doc.documentElement.dataset.theme, 'light');
  assert.equal(doc.documentElement.style.colorScheme, 'light');
  assert.equal(doc.classes.has('light'), true);

  const disposeTheme = service.register({
    id: 'ocean',
    label: 'Ocean',
    variants: {
      light: {'accent': '#0077aa'},
      dark: {'accent': '#33ccff'},
    },
  });
  service.selectTheme('ocean');
  assert.equal(doc.props.get('--lx-accent'), '#0077aa');
  assert.equal(doc.documentElement.dataset.lxTheme, 'ocean');

  // 系统切到暗色
  service.setSystemDark(true);
  assert.equal(doc.documentElement.dataset.theme, 'dark');
  assert.equal(doc.props.get('--lx-accent'), '#33ccff');

  // 卸载主题后精确移除 --lx-accent，回落 tokens.css 默认值
  disposeTheme();
  assert.equal(doc.props.has('--lx-accent'), false);
  assert.equal(doc.documentElement.dataset.lxTheme, '');

  // ThemeApplier 跳过相同 revision 重复写入
  const applier = new ThemeApplier(doc);
  const snap = service.getSnapshot();
  applier.apply(snap);
  applier.apply(snap);

  unbind();
});
