package com.summit.dp.workflow.infrastructure.tools.terminal.backend;

import com.summit.dp.task.domain.model.Task;
import com.summit.dp.task.domain.repository.TaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 任务终态只落库，不触发任何自动续跑。
 *
 * <p>结果由 agent 用 {@code manage_command} 主动查：任务可能比发起它的执行活得更久，
 * 而「任务结束就拉起一轮」会把已经收口的会话重新烧起来。</p>
 */
@Service
@RequiredArgsConstructor
public class BackgroundTaskCompletion {
    private final TaskRepository repository;

    @Transactional
    public void save(Task task) {
        repository.updateById(task);
    }
}
