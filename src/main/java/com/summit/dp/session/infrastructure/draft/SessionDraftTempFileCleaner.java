package com.summit.dp.session.infrastructure.draft;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 启动时清掉草稿目录里的 {@code *.json.tmp} 残留。
 *
 * <p>原子写自己会改名，留下的临时文件只可能是上一次崩在「写完临时文件、还没改名」之间；
 * 那时目标文件仍是上一版内容，临时文件没有任何读者。放在启动期做，是因为它天然幂等且
 * 不需要任何定时器 —— 草稿本身也不做周期保存。</p>
 *
 * <p>顺序排在最后：不依赖库，也不该拖慢建库与正文迁移。</p>
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@RequiredArgsConstructor
public class SessionDraftTempFileCleaner implements ApplicationRunner {

    private final LocalSessionDraftFileStore drafts;

    @Override
    public void run(ApplicationArguments args) {
        int removed = drafts.deleteTempFiles();
        if (removed > 0) {
            log.info("清理草稿临时文件: removed={}", removed);
        }
    }
}
