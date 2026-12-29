/**
 * 宿主统一目录选择入口：本机系统目录框 / 远端后端目录浏览。
 *
 * <p>判据与「新建项目」同一条：{@link isLocalBackend} —— 后端就在本机时才弹系统目录框
 * （选出的路径后端直接看得到）；后端在另一台机器或纯浏览器里改走 {@code /workspace/browse}
 * 的远端目录弹窗，否则选出来的是客户端路径，后端毫无意义。</p>
 *
 * <p>状态挂在模块级（与 useConfirm 同款），宿主根只挂一份弹窗；调用方拿到的是选中的绝对路径，
 * 取消返回 null。</p>
 */
import {ref} from 'vue';
import {isLocalBackend} from '../utils/apiConfig';
import {openDirectoryPicker} from '../utils/platform';

export interface DirectoryPickerState {
  readonly open: boolean;
  /** 等待中的调用方；弹窗关闭时用它把结果交回去。 */
  readonly resolve: ((value: string | null) => void) | null;
}

const state = ref<DirectoryPickerState>({open: false, resolve: null});

/** 弹出目录选择器；返回选中的绝对路径，取消返回 null。 */
export async function pickDirectory(): Promise<string | null> {
  if (await isLocalBackend()) {
    return openDirectoryPicker();
  }
  return new Promise<string | null>(resolve => {
    state.value = {open: true, resolve};
  });
}

/** 弹窗侧的只读状态与结算出口。 */
export function useDirectoryPicker() {
  const settle = (value: string | null): void => {
    const pending = state.value.resolve;
    state.value = {open: false, resolve: null};
    pending?.(value);
  };
  return {state, settle};
}
