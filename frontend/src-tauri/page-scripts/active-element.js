/**
 * 读取当前焦点元素摘要：填表前用它判断输入是否真的落到了目标框里。
 *
 * <p>只回标签名、id、可编辑性、值长度与是否为密码框，不回内容——值可能包含用户隐私。</p>
 */

const el = document.activeElement;
if (!el) return null;
const tag = el.tagName || '';
const isEditable = tag === 'INPUT' || tag === 'TEXTAREA' || Boolean(el.isContentEditable);
const valueLength = typeof el.value === 'string' ? el.value.length : (el.isContentEditable ? (el.textContent || '').length : undefined);
return {tag, id: el.id || '', isEditable, isPassword: lxIsPasswordInput(el), ...(valueLength !== undefined ? {valueLength} : {})};
