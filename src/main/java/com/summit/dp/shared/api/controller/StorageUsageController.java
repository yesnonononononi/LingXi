package com.summit.dp.shared.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.storage.DataDirectoryUsageReader;
import com.summit.dp.shared.storage.DataDirectoryUsageReader.UsageReport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据目录占用构成的接口层。
 *
 * <p><b>为什么不并进 {@code /execution/cleanup/preview}</b>：那个接口是「可回收量」的投影，
 * 回答的是「这次清理能删多少」；占用构成是存储层读侧，回答的是「这些数据各占多少」。
 * 两者判据不同、口径不同，挤进一个响应里只会让职责糊掉。</p>
 */
@RestController
@RequestMapping("/storage")
public class StorageUsageController {

    private final DataDirectoryUsageReader reader;

    public StorageUsageController(DataDirectoryUsageReader reader) {
        this.reader = reader;
    }

    /** 当前各类数据占用：文件侧已登记的根目录 + 数据库整文件各一条。 */
    @GetMapping("/usage")
    public Result<UsageReport> usage() {
        return Result.success(reader.read());
    }
}
