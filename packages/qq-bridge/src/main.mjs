import { homedir } from 'node:os';
import { join } from 'node:path';
import { loadConfig } from './config.mjs';
import { StateStore } from './state.mjs';
import { LingxiClient } from './lingxi.mjs';
import { OneBotClient } from './onebot.mjs';
import { Router } from './router.mjs';

const configPath = process.argv[2] ?? join(homedir(), '.lingxi', 'qq-bridge', 'config.json');
const log = (message) => console.log(`[qq-bridge] ${new Date().toISOString()} ${message}`);

const config = loadConfig(configPath);
const state = new StateStore(config.stateDir);
const lingxi = new LingxiClient({ ...config.lingxi, state, log });

const onebot = new OneBotClient({
  wsUrl: config.onebot.wsUrl,
  accessToken: config.onebot.accessToken,
  selfId: config.onebot.selfId,
  maxChunkChars: config.delivery.maxChunkChars,
  rateLimitPerMinute: config.delivery.rateLimitPerMinute,
  onMessage: (event) => {
    router.handle(event).catch((err) => log(`处理消息失败：${err.message}`));
  },
  log,
});

const router = new Router({ lingxi, onebot, config, state, log });

router.resume();
onebot.start();
log(`已启动：LingXi=${config.lingxi.baseUrl} OneBot=${config.onebot.wsUrl}`);

process.on('SIGINT', () => {
  log('收到 SIGINT，退出');
  onebot.stop();
  process.exit(0);
});
