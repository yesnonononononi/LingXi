export type BrowserSearchEngine = 'bing' | 'google' | 'baidu' | 'duckduckgo' | 'custom';

export type BrowserNewWindowBehavior = 'tab' | 'external';

/**
 * 浏览器与自动化配置（单一真源位于后端 settings.json 的 browser 节点，
 * 经由 userConfigStore 读写并实时同步至 Tauri 桌面壳内存态）。
 */
export interface BrowserSettings {
  autoOpenPanel: boolean;
  showAgentHud: boolean;
  actionTimeoutSec: number;
  allowLocalNetwork: boolean;
  blockedDomains: string[];
  confirmSensitiveActions: boolean;
  searchEngine: BrowserSearchEngine;
  customSearchUrl: string;
  newWindowBehavior: BrowserNewWindowBehavior;
  defaultZoom: number;
  allowDevtools: boolean;
  proxyUrl: string;
}

export type BrowserSettingsPatch = Partial<BrowserSettings>;

export interface BrowserDataInfo {
  dataDir: string;
  dataSizeBytes: number;
}

export const ACTION_TIMEOUT_OPTIONS = [5, 15, 30, 60] as const;
export const ZOOM_OPTIONS = [80, 90, 100, 110, 125, 150] as const;

export const DEFAULT_BROWSER_SETTINGS: BrowserSettings = {
  autoOpenPanel: true,
  showAgentHud: true,
  actionTimeoutSec: 15,
  allowLocalNetwork: true,
  blockedDomains: [],
  confirmSensitiveActions: false,
  searchEngine: 'bing',
  customSearchUrl: '',
  newWindowBehavior: 'tab',
  defaultZoom: 100,
  allowDevtools: true,
  proxyUrl: '',
};

const VALID_SEARCH_ENGINES = new Set<BrowserSearchEngine>([
  'bing',
  'google',
  'baidu',
  'duckduckgo',
  'custom',
]);

export function normalizeDomainRule(raw: string): string | null {
  let s = String(raw || '').trim().toLowerCase();
  if (!s) return null;
  const schemeIdx = s.indexOf('://');
  if (schemeIdx >= 0) s = s.slice(schemeIdx + 3);
  const slashIdx = s.indexOf('/');
  if (slashIdx >= 0) s = s.slice(0, slashIdx);
  const qIdx = s.indexOf('?');
  if (qIdx >= 0) s = s.slice(0, qIdx);
  const hashIdx = s.indexOf('#');
  if (hashIdx >= 0) s = s.slice(0, hashIdx);
  if (!s.startsWith('[')) {
    const colonIdx = s.lastIndexOf(':');
    if (colonIdx > 0 && /^\d+$/.test(s.slice(colonIdx + 1))) {
      s = s.slice(0, colonIdx);
    }
  }
  const wildcard = s.startsWith('*.');
  const stripped = s.replace(/^\*\./, '').replace(/^\.+/, '').replace(/\.+$/, '').trim();
  if (!stripped || /\s/.test(stripped)) return null;
  return wildcard ? `*.${stripped}` : stripped;
}

export function normalizeBrowserSettings(
  raw?: Partial<BrowserSettings> | null,
): BrowserSettings {
  const src = raw ?? {};
  const rawTimeout = typeof src.actionTimeoutSec === 'number' && Number.isFinite(src.actionTimeoutSec)
    ? Math.round(src.actionTimeoutSec)
    : DEFAULT_BROWSER_SETTINGS.actionTimeoutSec;
  const actionTimeoutSec = Math.min(120, Math.max(3, rawTimeout));

  const rawZoom = typeof src.defaultZoom === 'number' && Number.isFinite(src.defaultZoom)
    ? Math.round(src.defaultZoom)
    : DEFAULT_BROWSER_SETTINGS.defaultZoom;
  const defaultZoom = Math.min(200, Math.max(50, rawZoom));

  const rawEngine = String(src.searchEngine || '').trim().toLowerCase() as BrowserSearchEngine;
  const searchEngine: BrowserSearchEngine = VALID_SEARCH_ENGINES.has(rawEngine)
    ? rawEngine
    : DEFAULT_BROWSER_SETTINGS.searchEngine;

  const rawNewWindow = String(src.newWindowBehavior || '').trim().toLowerCase();
  const newWindowBehavior: BrowserNewWindowBehavior =
    rawNewWindow === 'external' ? 'external' : 'tab';

  const blockedDomains: string[] = [];
  if (Array.isArray(src.blockedDomains)) {
    for (const item of src.blockedDomains) {
      const norm = normalizeDomainRule(String(item ?? ''));
      if (norm && !blockedDomains.includes(norm)) {
        blockedDomains.push(norm);
      }
    }
  }

  return {
    autoOpenPanel: src.autoOpenPanel ?? DEFAULT_BROWSER_SETTINGS.autoOpenPanel,
    showAgentHud: src.showAgentHud ?? DEFAULT_BROWSER_SETTINGS.showAgentHud,
    actionTimeoutSec,
    allowLocalNetwork: src.allowLocalNetwork ?? DEFAULT_BROWSER_SETTINGS.allowLocalNetwork,
    blockedDomains,
    confirmSensitiveActions:
      src.confirmSensitiveActions ?? DEFAULT_BROWSER_SETTINGS.confirmSensitiveActions,
    searchEngine,
    customSearchUrl: String(src.customSearchUrl ?? '').trim(),
    newWindowBehavior,
    defaultZoom,
    allowDevtools: src.allowDevtools ?? DEFAULT_BROWSER_SETTINGS.allowDevtools,
    proxyUrl: String(src.proxyUrl ?? '').trim(),
  };
}

const SEARCH_ENGINE_SPECS: Record<
  Exclude<BrowserSearchEngine, 'custom'>,
  {hostParts: readonly string[]; queryPath: string}
> = {
  bing: {hostParts: ['www', 'bing', 'com'], queryPath: '/search?q='},
  google: {hostParts: ['www', 'google', 'com'], queryPath: '/search?q='},
  baidu: {hostParts: ['www', 'baidu', 'com'], queryPath: '/s?wd='},
  duckduckgo: {hostParts: ['duckduckgo', 'com'], queryPath: '/?q='},
};

export function buildSearchEngineUrl(
  query: string,
  engine: BrowserSearchEngine,
  customSearchUrl?: string,
): string {
  const encoded = encodeURIComponent(query.trim());
  if (engine === 'custom') {
    const template = String(customSearchUrl || '').trim();
    if (template) {
      if (template.includes('{q}')) {
        return template.replace(/\{q\}/g, encoded);
      }
      if (template.includes('%s')) {
        return template.replace(/%s/g, encoded);
      }
      return `${template}${encoded}`;
    }
  }
  const spec =
    engine !== 'custom' && SEARCH_ENGINE_SPECS[engine]
      ? SEARCH_ENGINE_SPECS[engine]
      : SEARCH_ENGINE_SPECS.bing;
  const scheme = ['https', '://'].join('');
  return `${scheme}${spec.hostParts.join('.')}${spec.queryPath}${encoded}`;
}

export function formatStorageBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let val = bytes;
  let idx = 0;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx += 1;
  }
  return idx === 0 ? `${Math.round(val)} B` : `${val.toFixed(1)} ${units[idx]}`;
}
