package com.marketai.backend.service.export;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.marketai.backend.entity.ReportExportTask;
import com.marketai.backend.mapper.ReportExportTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 导出任务持久化服务：创建、更新、查询、过期清理与启动恢复。
 *
 * <p>服务重启时，内存中的 pending/running 任务已无法继续执行，统一标记为 failed，
 * 由用户重新发起导出；过期任务每天凌晨清理一次，同时删除服务端文件。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportExportTaskService implements ApplicationRunner {

    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_RUNNING = "running";
    private static final String STATUS_FAILED = "failed";
    private static final String INTERRUPTED_MESSAGE = "服务重启，导出任务已中断，请重新导出";

    private final ReportExportTaskMapper taskMapper;

    /**
     * 落库新任务，insert 后回填自增主键。
     */
    public ReportExportTask create(ReportExportTask task) {
        taskMapper.insert(task);
        return task;
    }

    /**
     * 按主键更新任务状态与进度。
     */
    public void update(ReportExportTask task) {
        taskMapper.updateById(task);
    }

    public ReportExportTask findById(Long taskId) {
        if (taskId == null) {
            return null;
        }
        return taskMapper.selectById(taskId);
    }

    /**
     * 按不可猜的下载 token 查询任务；token 为空时返回 null。
     */
    public ReportExportTask findByDownloadToken(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        return taskMapper.selectOne(new LambdaQueryWrapper<ReportExportTask>()
                .eq(ReportExportTask::getDownloadToken, token)
                .last("LIMIT 1"));
    }

    /**
     * 启动时把未完成任务标记为 failed，避免前端永久轮询。
     */
    @Override
    public void run(ApplicationArguments args) {
        LambdaUpdateWrapper<ReportExportTask> wrapper = new LambdaUpdateWrapper<ReportExportTask>()
                .in(ReportExportTask::getStatus, STATUS_PENDING, STATUS_RUNNING)
                .set(ReportExportTask::getStatus, STATUS_FAILED)
                .set(ReportExportTask::getErrorMessage, INTERRUPTED_MESSAGE);
        int count = taskMapper.update(null, wrapper);
        if (count > 0) {
            log.warn("启动恢复：{} 个未完成的导出任务已标记为失败", count);
        }
    }

    /**
     * 每天 03:00 清理过期任务及其文件；单条失败不影响其他任务。
     */
    @Scheduled(cron = "0 0 3 * * ?")
    public void cleanupExpired() {
        List<ReportExportTask> expired;
        try {
            expired = taskMapper.selectList(new LambdaQueryWrapper<ReportExportTask>()
                    .lt(ReportExportTask::getExpiresAt, LocalDateTime.now()));
        } catch (Exception e) {
            log.warn("查询过期导出任务失败: {}", e.getMessage());
            return;
        }
        if (expired == null || expired.isEmpty()) {
            return;
        }
        for (ReportExportTask task : expired) {
            deleteFileQuietly(task);
            try {
                taskMapper.deleteById(task.getId());
            } catch (Exception e) {
                log.warn("删除过期导出任务失败: taskId={}, error={}", task.getId(), e.getMessage());
            }
        }
        log.info("已清理 {} 个过期导出任务", expired.size());
    }

    private void deleteFileQuietly(ReportExportTask task) {
        if (!StringUtils.hasText(task.getFilePath())) {
            return;
        }
        try {
            Files.deleteIfExists(Path.of(task.getFilePath()));
        } catch (IOException | RuntimeException e) {
            log.warn("删除过期导出文件失败: taskId={}, error={}", task.getId(), e.getMessage());
        }
    }
}
