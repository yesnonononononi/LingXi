package com.summit.lx.git.domain.model;

/**
 * 一个远端仓库。
 *
 * @param name     远端名
 * @param fetchUrl 拉取地址
 * @param pushUrl  推送地址
 */
public record GitRemote(String name, String fetchUrl, String pushUrl) {
}
