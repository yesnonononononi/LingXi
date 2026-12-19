// 发布态在 Windows 上隐藏控制台黑窗口，不能删除此属性。
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    lingxi_desktop_lib::run()
}
