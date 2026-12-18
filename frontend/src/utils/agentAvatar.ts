/**
 * 子代理头像兜底：子会话没有头像字段，统一按名字生成「首字母 + 稳定底色」头像。
 *
 * <p>首字母：拉丁字母取首字符大写；汉字取拼音首字母（拼音没有 i / u / v 开头，只有 23 个）；
 * 其余字符原样大写，空名字退化成 `?`。</p>
 *
 * <p>底色由名字哈希取模选出，同一个名字每次渲染颜色不变。白字在明暗两套主题下都可读，
 * 所以底色不走主题令牌 —— 头像色是身份标识，不该随换肤变化。</p>
 */

/** 拼音首字母表（无 i / u / v 开头） */
const PINYIN_INITIALS = 'abcdefghjklmnopqrstwxyz';

/** 每个首字母区间的起始汉字（按 zh-CN 拼音排序的边界字） */
const PINYIN_BOUNDARIES = '阿八嚓哒妸发旮哈讥咔垃妈拿噢趴七然撒他哇夕丫匝';

/** 头像底色盘：中高饱和，白字可读 */
const AVATAR_COLORS = [
  '#4f46e5',
  '#0284c7',
  '#0d9488',
  '#059669',
  '#d97706',
  '#ea580c',
  '#e11d48',
  '#7c3aed',
];

const HAN_RE = /\p{Script=Han}/u;

/** 名字 → 头像首字母（英文首字母大写，汉字取拼音首字母） */
export const agentAvatarLetter = (name: string): string => {
  const first = Array.from((name ?? '').trim())[0];
  if (!first) return '?';
  if (!HAN_RE.test(first)) return first.toUpperCase();
  for (let i = PINYIN_BOUNDARIES.length - 1; i >= 0; i -= 1) {
    if (first.localeCompare(PINYIN_BOUNDARIES[i], 'zh-CN') >= 0) {
      return PINYIN_INITIALS[i].toUpperCase();
    }
  }
  return 'A';
};

/** 名字 → 头像底色（同一名字恒定，纯展示用哈希，不追求散列质量） */
export const agentAvatarColor = (name: string): string => {
  let hash = 0;
  for (const ch of name ?? '') {
    hash = (hash * 31 + (ch.codePointAt(0) ?? 0)) >>> 0;
  }
  return AVATAR_COLORS[hash % AVATAR_COLORS.length];
};
