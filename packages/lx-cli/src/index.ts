#!/usr/bin/env node
/**
 * LingXi CLI 入口（lx / lx.cmd）：
 * - lx --version
 * - lx pair --code <接入码> [--name <设备名>] [--kind DESKTOP] [--url <base>]
 * - lx acp [--url <base>] [--token <token>]
 * - lx status [--url <base>] [--token <token>]
 * - lx sessions ls [--cwd <dir>] [--url <base>] [--token <token>]
 * - lx sessions new [--cwd <dir>] [--mode <mode>] [--model <id>] [--permission <mode>] [--url <base>] [--token <token>]
 * - lx run "<prompt>" [--session <id>] [--cwd <dir>] [--mode <mode>] [--model <id>] [--permission <mode>] [--url <base>] [--token <token>]
 *
 * 凭证：`--token` > `LINGXI_TOKEN` > 用本机设备身份自举（见 credentials.ts，`lx pair` 建立这份身份）。
 */
import { parseArgs } from 'node:util';
import { LingXiClient } from './client.js';
import { runAcpBridge } from './acp-bridge.js';
import { pairDevice, resolveAccessToken } from './credentials.js';
import { LX_VERSION } from './version.js';

const DEFAULT_HOST = '127.0.0.1';
/** 与后端 server.port 对齐（默认 8088）；dev 档 vite 代理目标是 8089，用 --url 指定。 */
const DEFAULT_PORT = 8088;

function resolveBaseUrl(flagUrl?: string): string {
  return flagUrl || process.env.LINGXI_BASE_URL || `http://${DEFAULT_HOST}:${DEFAULT_PORT}`;
}

function printHelp(): void {
  process.stderr.write(
    [
      'Usage: lx <command> [options]',
      '',
      'Commands:',
      '  acp                         Start stateless ACP v1 stdio bridge',
      '  status                      Check backend availability',
      '  sessions ls                 List sessions (optional --cwd)',
      '  sessions new                Create or reuse a draft session',
      '  run "<prompt>"              Send a prompt and stream output',
      '  pair --code <code>          Pair this machine with a backend using a one-time access code',
      '',
      'Options:',
      '  --version                   Print CLI version (semver)',
      '  --code <code>               One-time access code issued by the backend',
      '  --name <deviceName>         Device display name for pair (default: hostname)',
      '  --kind <DESKTOP|MOBILE>     Device kind for pair (default: DESKTOP)',
      '  --url <baseUrl>             Backend base URL (default http://127.0.0.1:8088, or LINGXI_BASE_URL env)',
      '  --token <token>             Device access token (or LINGXI_TOKEN env); backend requires Bearer auth',
      '  --cwd <dir>                 Normalized working directory path',
      '  --session <id>              Target session ID for run',
      '  --mode <mode>               AUTO | PLAN | ASK',
      '  --model <id>                Session-level modelId override',
      '  --permission <mode>         APPROVAL_REQUIRED | DELEGATED_APPROVAL | FULL_ACCESS',
      '',
    ].join('\n'),
  );
}

async function main(): Promise<void> {
  const { values, positionals } = parseArgs({
    allowPositionals: true,
    strict: false,
    options: {
      url: { type: 'string' },
      token: { type: 'string' },
      cwd: { type: 'string' },
      session: { type: 'string' },
      mode: { type: 'string' },
      model: { type: 'string' },
      permission: { type: 'string' },
      code: { type: 'string' },
      name: { type: 'string' },
      kind: { type: 'string' },
      version: { type: 'boolean', short: 'v' },
      help: { type: 'boolean', short: 'h' },
    },
  });

  if (values.version) {
    process.stdout.write(`${LX_VERSION}\n`);
    return;
  }
  if (values.help || positionals.length === 0) {
    printHelp();
    process.exit(values.help ? 0 : 1);
  }

  const baseUrl = resolveBaseUrl(typeof values.url === 'string' ? values.url : undefined);
  const [cmd, sub] = positionals;
  if (cmd === 'pair') {
    // 接入前本机还没有凭证：不经凭证自举，直接用接入码登记设备。
    const code = typeof values.code === 'string' ? values.code : '';
    if (!code.trim()) {
      process.stderr.write('[lx] pair 需要 --code <接入码>\n');
      process.exit(1);
    }
    const paired = await pairDevice(baseUrl, code, {
      deviceName: typeof values.name === 'string' ? values.name : undefined,
      kind: typeof values.kind === 'string' ? values.kind : undefined,
    });
    process.stdout.write(
      `已接入 ${baseUrl}：设备 ${paired.deviceName}（${paired.deviceId}，${paired.kind}），` +
        `实例 ${paired.instanceId}\n设备身份与台账：${paired.directory}\n`,
    );
    return;
  }

  const token = await resolveAccessToken(
    baseUrl,
    typeof values.token === 'string' ? values.token : process.env.LINGXI_TOKEN,
  );
  const client = new LingXiClient(baseUrl, token);

  switch (cmd) {
    case 'acp':
      await runAcpBridge(client);
      return;
    case 'status': {
      const list = await client.listSessions({ pageSize: 1 });
      process.stdout.write(`OK (${client.baseUrl}, sampleSessions=${list.length})\n`);
      return;
    }
    case 'sessions': {
      if (sub === 'ls') {
        const list = await client.listSessions({
          cwd: typeof values.cwd === 'string' ? values.cwd : undefined,
        });
        process.stdout.write(`${JSON.stringify(list, null, 2)}\n`);
        return;
      }
      if (sub === 'new') {
        const created = await client.createSession({
          cwd: typeof values.cwd === 'string' ? values.cwd : process.cwd(),
          mode: typeof values.mode === 'string' ? values.mode : undefined,
          modelId: typeof values.model === 'string' ? values.model : undefined,
          permissionMode: typeof values.permission === 'string' ? values.permission : undefined,
        });
        process.stdout.write(`${JSON.stringify(created, null, 2)}\n`);
        return;
      }
      printHelp();
      process.exit(1);
      return;
    }
    case 'run': {
      const text = positionals.slice(1).join(' ').trim();
      if (!text) {
        process.stderr.write('[lx] missing prompt text\n');
        process.exit(1);
      }
      const modelId = typeof values.model === 'string' ? values.model : undefined;
      const permissionMode = typeof values.permission === 'string' ? values.permission : undefined;
      let sessionId: string;
      if (typeof values.session === 'string') {
        sessionId = values.session;
        // 既有会话上要改模型/权限档只能改会话配置；只随 prompt 发是不会生效的。
        if (modelId !== undefined || permissionMode !== undefined) {
          await client.patchConfig(sessionId, {modelId, permissionMode});
        }
      } else {
        sessionId = (await client.createSession({
          cwd: typeof values.cwd === 'string' ? values.cwd : process.cwd(),
          modelId,
          permissionMode,
        })).sessionId;
      }

      const controller = new AbortController();
      let resolveReady!: () => void;
      let rejectReady!: (err: Error) => void;
      const ready = new Promise<void>((resolve, reject) => {
        resolveReady = resolve;
        rejectReady = reject;
      });

      const streamTask = client
        .subscribeEvents(
          sessionId,
          (envelope) => {
            const evt = envelope.event;
            if (evt.type === 'agent_message_chunk' && evt.text) {
              process.stdout.write(evt.text);
            } else if (evt.type === 'permission_request') {
              const id = evt.interactionId ?? '<interactionId>';
              const title = evt.title ? `（${evt.title}）` : '';
              process.stderr.write(
                `\n[lx] 等待审批${title}: sessionId=${sessionId} interactionId=${id}。` +
                  `可在 LingXi 桌面端处理，或调用 POST ${client.baseUrl}/sessions/${sessionId}/interactions/${id}` +
                  `（{"action":"approve"|"reject"}）；免审批运行可传 --permission FULL_ACCESS\n`,
              );
            } else if (evt.type === 'elicitation_request') {
              const id = evt.interactionId ?? '<interactionId>';
              const prompt = evt.prompt ? `（${evt.prompt}）` : '';
              process.stderr.write(
                `\n[lx] 等待提问回答${prompt}: sessionId=${sessionId} interactionId=${id}。` +
                  `可在 LingXi 桌面端处理，或调用 POST ${client.baseUrl}/sessions/${sessionId}/interactions/${id}` +
                  `（{"action":"answer","text":"..."}）\n`,
              );
            } else if (evt.type === 'turn_completed') {
              if (evt.errorMessage) process.stderr.write(`\n[error] ${evt.errorMessage}\n`);
              else process.stdout.write('\n');
              controller.abort();
            }
          },
          controller.signal,
          resolveReady,
        )
        .catch((err) => {
          if (!controller.signal.aborted) {
            rejectReady(err instanceof Error ? err : new Error(String(err)));
            throw err;
          }
        });

      await ready;
      await client.sendPrompt(sessionId, {
        prompt: [{ type: 'text', text }],
        mode: typeof values.mode === 'string' ? values.mode : undefined,
      });
      await streamTask;
      return;
    }
    default:
      process.stderr.write(`[lx] unknown command: ${cmd}\n`);
      printHelp();
      process.exit(1);
  }
}

main().catch((err) => {
  process.stderr.write(`[lx] ${err instanceof Error ? err.message : String(err)}\n`);
  process.exit(1);
});
