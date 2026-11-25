/**
 * 首发延迟审计（前端半段）：从「点发送」到「首字上屏」。
 *
 * <p>为什么后端日志不够：后端从「收到请求」开始计时，用户从「点按钮」开始感知，
 * 中间隔着「等会话流就绪（READY）」这一段往返 —— 它在后端时序里是空白，却是新会话与
 * 切会话后最常被误判成「后端慢」的地方。</p>
 *
 * <p>只在 {@code localStorage.lxLatencyAudit === '1'} 时启用；关闭时每个入口只是一次布尔判断，
 * 不留任何计时对象。输出走 {@code console.info}，按行粘进文件后与后端日志一起交给聚合脚本。</p>
 */

/** 一行审计采样的各个时刻；0 表示这一段没有发生（例如流本来就已经就绪）。 */
interface SendSample {
  commandId: string;
  t0: number;
  t1: number;
  t2: number;
  executionId?: string;
}

const FLAG_KEY = 'lxLatencyAudit';

let current: SendSample | null = null;
let emitted = false;

function enabled(): boolean {
  try {
    return localStorage.getItem(FLAG_KEY) === '1';
  } catch (error) {
    console.warn('读取首发延迟审计开关失败:', error);
    return false;
  }
}

/** 一次发送的起点：必须在等订阅之前调用，否则测出来的是「就绪之后」。 */
export function beginSend(commandId: string | null | undefined): void {
  current = enabled() && commandId ? {commandId, t0: Date.now(), t1: 0, t2: 0} : null;
  emitted = false;
}

/** 会话流就绪：后端此时才保证「发出去的事件有桶可投」。 */
export function markStreamReady(): void {
  if (current && current.t1 === 0) current.t1 = Date.now();
}

/** 受理回执到手：服务端已完成登记，之后只剩调度与模型。 */
export function markAccepted(): void {
  if (current && current.t2 === 0) current.t2 = Date.now();
}

/** 本轮没发出去（失败 / 本地取消）：丢掉采样，否则会挂到下一轮的首帧上，量出一个假地址。 */
export function cancelSend(): void {
  current = null;
  emitted = false;
}

/**
 * 首个增量帧到达。
 *
 * <p>用两帧 rAF 近似「首字真正画出来」：一帧是样式计算，第二帧才是绘制提交。
 * 页面在后台时 rAF 不跑，这一条就收不到 —— 审计本来就必须在前台看着才有意义。</p>
 */
export function observeFirstDelta(executionId: string | null | undefined): void {
  const sample = current;
  if (!enabled() || !sample || emitted) return;
  emitted = true;
  sample.executionId = executionId ?? undefined;
  const t7 = Date.now();
  const finish = (): void => {
    publish(sample, t7, Date.now());
    current = null;
  };
  if (typeof requestAnimationFrame === 'function') {
    requestAnimationFrame(() => requestAnimationFrame(finish));
  } else {
    setTimeout(finish, 0);
  }
}

/** 输出一行与后端同形的审计日志：{@code trace} 用命令标识，后端受理阶段用的是同一个键。 */
function publish(sample: SendSample, t7: number, t8: number): void {
  const fields: string[] = [`trace=${sample.commandId}`, 'pt=ui', `t0=${sample.t0}`];
  if (sample.t1 > 0) fields.push(`t1=${sample.t1}`);
  if (sample.t2 > 0) fields.push(`t2=${sample.t2}`);
  fields.push(`t7=${t7}`, `t8=${t8}`);
  if (sample.executionId) fields.push(`exec=${sample.executionId}`);
  console.info(`首发延迟: ${fields.join(', ')}`);
}
