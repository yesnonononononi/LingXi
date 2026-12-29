package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitRemote;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析 {@code git remote -v} 的输出。
 *
 * <p>同一个远端会出现 fetch 与 push 两行，按远端名合并成一条。</p>
 */
public final class GitRemoteParser {

    private static final String FETCH_SUFFIX = " (fetch)";
    private static final String PUSH_SUFFIX = " (push)";

    private GitRemoteParser() {
    }

    /**
     * 解析远端列表。
     *
     * @param raw {@code git remote -v} 的输出
     * @return 远端条目，按 git 输出顺序
     */
    public static List<GitRemote> parse(String raw) {
        Map<String, String[]> byName = new LinkedHashMap<>();
        for (String line : raw.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab < 0) {
                continue;
            }
            String name = line.substring(0, tab);
            String rest = line.substring(tab + 1);
            String[] urls = byName.computeIfAbsent(name, key -> new String[2]);
            if (rest.endsWith(FETCH_SUFFIX)) {
                urls[0] = rest.substring(0, rest.length() - FETCH_SUFFIX.length());
            } else if (rest.endsWith(PUSH_SUFFIX)) {
                urls[1] = rest.substring(0, rest.length() - PUSH_SUFFIX.length());
            }
        }
        List<GitRemote> items = new ArrayList<>(byName.size());
        byName.forEach((name, urls) -> items.add(new GitRemote(name, urls[0], urls[1])));
        return items;
    }
}
