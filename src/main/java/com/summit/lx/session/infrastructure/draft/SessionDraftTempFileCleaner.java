package com.summit.lx.session.infrastructure.draft;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 启动就绪后异步清掉草稿目录里的 {@code *.json.tmp} 残留。
 *
 * <p>原子写自己会改名，留下的临时文件只可能是上一次崩在「写完临时文件、还没改名」之间；
 * 那时目标文件仍是上一版内容，临时文件没有任何读者。放在启动就绪后的虚拟线程执行，
 * 既保持天然幂等，又不阻塞 {@code /startup/ready}。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionDraftTempFileCleaner {

    private final LocalSessionDraftFileStore drafts;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        Thread.ofVirtual().name("draft-temp-cleaner").start(this::cleanTempFiles);
    }

    public void cleanTempFiles() {
        try {
            int removed = drafts.deleteTempFiles();
            if (removed > 0) {
                log.info("清理草稿临时文件: removed={}", removed);
            }
        } catch (Exception error) {
            log.warn("清理草稿临时文件失败", error);
        }
    }
}
