const COMMAND = /^\/([a-zA-Z]+)(?:\s+([\s\S]*))?$/;

/**
 * 白名单判据：只认 QQ 号，不认昵称 / 群名片 / 群主身份。
 *
 * <p>顺序：先看号在不在名单里，再看场景 —— 群聊还要求「在白名单群」且「@了机器人」。</p>
 */
export function isAllowed(event, access) {
  if (!access.allowUsers.includes(event.userId)) return false;
  if (event.messageType === 'private') return true;
  if (event.messageType === 'group') return access.allowGroups.includes(event.groupId) && event.atSelf;
  return false;
}

/** 解析 `/xxx rest` 形式的命令；不是命令返回 null。 */
export function parseCommand(text) {
  const matched = COMMAND.exec(text.trim());
  return matched ? { name: matched[1].toLowerCase(), rest: (matched[2] ?? '').trim() } : null;
}
