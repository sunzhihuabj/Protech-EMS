package com.projlife.org.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 日志保留策略（R32 专家评审 DBA C-1 P1 落地：sys_operation_log / ai_call_log 零治理——
 * 12 个月推演 5-14GB 且查询无索引面放大）。
 *
 * 设计口径：
 * - 保留天数可配（默认 180 天，DBA 建议 180 天滚动）；
 * - 分批 DELETE（LIMIT 1000）循环防大事务/锁表——日志表增长最快，一次性 DELETE 全量会锁表；
 * - ai_call_log 的 request_json/response_json 为大字段，删除同样走分批；
 * - 返回三表删除行数合计供 job 日志留痕。
 */
@Service
public class LogRetentionService {

    private static final Logger log = LoggerFactory.getLogger(LogRetentionService.class);
    private static final int BATCH = 1000;

    private final JdbcTemplate jdbcTemplate;

    @Value("${projlife.log.retention-days:180}")
    private int retentionDays;

    @Value("${projlife.log.retention-enabled:true}")
    private boolean retentionEnabled;

    public LogRetentionService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 执行三表滚动清理，返回 [operationLog, aiCallLog] 删除行数（供 job 日志） */
    public int[] retain() {
        if (!retentionEnabled) {
            return new int[]{-1, -1};
        }
        int opLog = deleteBatches("sys_operation_log", retentionDays);
        int aiLog = deleteBatches("ai_call_log", retentionDays);
        log.info("日志保留清理完成 retentionDays={} operationLog={} aiCallLog={}", retentionDays, opLog, aiLog);
        return new int[]{opLog, aiLog};
    }

    /** 单表分批删除：每批 1000 行直至无命中（避免长事务与 undo 膨胀）。
     *  截止时间 Java 侧计算后作参数传入（H2 MODE=MySQL 无 DATE_SUB，跨库可移植口径）。 */
    private int deleteBatches(String table, int days) {
        int total = 0;
        java.sql.Timestamp cutoff = java.sql.Timestamp.valueOf(
                java.time.LocalDateTime.now().minusDays(days));
        try {
            while (true) {
                int deleted = jdbcTemplate.update(
                        "DELETE FROM " + table + " WHERE created_at < ? LIMIT " + BATCH,
                        cutoff);
                total += deleted;
                if (deleted < BATCH) {
                    break;
                }
            }
        } catch (Exception ex) {
            log.warn("{} 保留清理失败（已删 {} 行） err={}", table, total, ex.getMessage());
        }
        return total;
    }
}
