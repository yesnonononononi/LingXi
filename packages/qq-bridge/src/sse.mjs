/**
 * SSE 帧解析：只认 `event:` / `data:`，空行收帧，`:` 开头是注释（心跳帧）。
 *
 * <p>单独拆出来的原因是它可以脱离网络单测 —— 分片边界（一帧被 TCP 切成两段）是最容易写错的地方。</p>
 */
export function createSseParser(onFrame) {
  let buffer = '';
  let event = null;
  let data = [];

  return (chunk) => {
    buffer += chunk;
    let newline;
    while ((newline = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, newline).replace(/\r$/, '');
      buffer = buffer.slice(newline + 1);

      if (line === '') {
        if (data.length > 0) onFrame({ event: event ?? 'message', data: data.join('\n') });
        event = null;
        data = [];
        continue;
      }
      if (line.startsWith(':')) continue;

      const colon = line.indexOf(':');
      const field = colon < 0 ? line : line.slice(0, colon);
      let value = colon < 0 ? '' : line.slice(colon + 1);
      if (value.startsWith(' ')) value = value.slice(1);

      if (field === 'event') event = value;
      else if (field === 'data') data.push(value);
    }
  };
}
