import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DEFAULT_FILE_ICON_SPEC,
  FOLDER_ICON_SPEC,
  FOLDER_OPEN_ICON_SPEC,
  renderFileExtensionIconSvg,
  resolveFileExtensionIcon,
} from '../src/utils/fileExtensionIcons';

test('按常见后缀名解析对应 SVG 图标且大小写不敏感', () => {
  assert.equal(resolveFileExtensionIcon('index.html').id, 'html');
  assert.equal(resolveFileExtensionIcon('INDEX.HTML').id, 'html');
  assert.equal(resolveFileExtensionIcon('src/components/WorkspaceFileTree.vue').id, 'vue');
  assert.equal(resolveFileExtensionIcon('D:\\Code\\LingXi\\frontend\\src\\utils\\localFileLink.ts').id, 'ts');
  assert.equal(resolveFileExtensionIcon('ChatController.java').id, 'java');
  assert.equal(resolveFileExtensionIcon('src-tauri/src/lib.rs').id, 'rust');
  assert.equal(resolveFileExtensionIcon('pom.xml').id, 'xml');
  assert.equal(resolveFileExtensionIcon('application.yml').id, 'yaml');
  assert.equal(resolveFileExtensionIcon('AGENTS.md').id, 'markdown');
  assert.equal(resolveFileExtensionIcon('hero.png').id, 'image');
  assert.equal(resolveFileExtensionIcon('logo.svg').id, 'svg');
});

test('特殊文件名、前缀与双后缀优先于普通单后缀', () => {
  assert.equal(resolveFileExtensionIcon('package.json').id, 'npm');
  assert.equal(resolveFileExtensionIcon('package-lock.json').id, 'lock');
  assert.equal(resolveFileExtensionIcon('Dockerfile').id, 'docker');
  assert.equal(resolveFileExtensionIcon('Dockerfile.prod').id, 'docker');
  assert.equal(resolveFileExtensionIcon('docker-compose.yml').id, 'docker');
  assert.equal(resolveFileExtensionIcon('.env.local').id, 'env');
  assert.equal(resolveFileExtensionIcon('LICENSE').id, 'license');
  assert.equal(resolveFileExtensionIcon('filePreview.test.ts').id, 'test');
  assert.equal(resolveFileExtensionIcon('global.d.ts').id, 'ts');
});

test('目录两态与未知后缀兜底', () => {
  assert.equal(resolveFileExtensionIcon('components', { dir: true, open: false }).id, FOLDER_ICON_SPEC.id);
  assert.equal(resolveFileExtensionIcon('components', { dir: true, open: true }).id, FOLDER_OPEN_ICON_SPEC.id);
  assert.equal(resolveFileExtensionIcon('frontend/src/').id, FOLDER_ICON_SPEC.id);
  assert.equal(resolveFileExtensionIcon('unknown.xyz').id, DEFAULT_FILE_ICON_SPEC.id);
  assert.equal(resolveFileExtensionIcon('').id, DEFAULT_FILE_ICON_SPEC.id);
});

test('Markdown 内联 SVG 序列化带明暗色变量与图标标识', () => {
  const htmlSvg = renderFileExtensionIconSvg('/D:/repo/index.html');
  assert.match(htmlSvg, /class="lx-local-file-icon"/);
  assert.match(htmlSvg, /data-file-icon="html"/);
  assert.match(htmlSvg, /--lx-fi-dark:#/);
  assert.match(htmlSvg, /--lx-fi-light:#/);

  const dirSvg = renderFileExtensionIconSvg('/D:/repo/src/', { dir: true });
  assert.match(dirSvg, /data-file-icon="folder"/);
});
