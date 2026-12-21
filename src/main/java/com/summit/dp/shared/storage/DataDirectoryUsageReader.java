package com.summit.dp.shared.storage;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.dp.shared.config.PlainLongSerializer;

import java.util.List;

/**
 * 数据目录占用构成的读侧端口：一次调用给出各类已登记数据的实测字节。
 *
 * <p><b>为什么只报文件系统口径</b>：库内按消息类型拆不出物理占用 —— MVStore 是单文件、
 * 死块永不回收，{@code DISK_SPACE_USED} 与 {@code OCTET_LENGTH} 给的都是活数据的逻辑字节，
 * 与库文件体积不是一回事；把两种口径混在同一根轴上，柱子加起来永远对不上磁盘。
 * 所以数据库整个文件算一条，其余按 {@link DataDirectoryRoot} 分类。</p>
 *
 * <p><b>为什么扫描不可省</b>：文件系统没有「目录体积」可读（{@code Files.size(dir)} 恒为 0），
 * 能做的只有递归 stat；只读属性不读正文，因此成本按文件数计、与字节数无关。</p>
 */
public interface DataDirectoryUsageReader {

    /** 统计当前占用；到时限会提前停下并在结果里置 {@code partial}。 */
    UsageReport read();

    /** 数据库整文件的条目名：它不是目录，不进 {@link DataDirectoryRoot}。 */
    String DATABASE_KEY = "DATABASE";

    /** 一类数据：{@code key} 取 {@link DataDirectoryRoot} 枚举名，或 {@link #DATABASE_KEY}。 */
    record UsageEntry(String key,
                      @JsonSerialize(using = PlainLongSerializer.class) long bytes,
                      @JsonSerialize(using = PlainLongSerializer.class) long fileCount) { }

    /**
     * @param entries    已登记类别的占用；未登记目录（历史残留）不计入，各条之和不等于目录总大小
     * @param totalBytes 各条之和
     * @param partial    是否到时限截断 —— 截断后的数字不能当完整合计展示
     */
    record UsageReport(List<UsageEntry> entries,
                       @JsonSerialize(using = PlainLongSerializer.class) long totalBytes,
                       boolean partial) { }
}
