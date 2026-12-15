import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

/**
 * 桥的本地状态：设备密钥、后端身份、QQ↔会话绑定。
 *
 * <p>写盘一律「临时文件 + 原子替换 + 0600」：写到一半掉电留下半截 JSON，
 * 下次读出来就是「身份损坏」，等于把自己踢下线。</p>
 */
export class StateStore {
  constructor(dir) {
    this.dir = dir;
    mkdirSync(dir, { recursive: true, mode: 0o700 });
  }

  loadIdentity() {
    return this.#read('identity.json');
  }

  saveIdentity(identity) {
    this.#write('identity.json', identity);
  }

  loadPinned() {
    return this.#read('pinned.json') ?? {};
  }

  savePinned(pinned) {
    this.#write('pinned.json', pinned);
  }

  loadBindings() {
    return this.#read('bindings.json') ?? { bindings: {}, dedup: {} };
  }

  saveBindings(state) {
    this.#write('bindings.json', state);
  }

  #read(name) {
    const file = join(this.dir, name);
    return existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : null;
  }

  #write(name, value) {
    const file = join(this.dir, name);
    const tmp = `${file}.tmp`;
    writeFileSync(tmp, JSON.stringify(value, null, 2), { mode: 0o600 });
    renameSync(tmp, file);
  }
}
