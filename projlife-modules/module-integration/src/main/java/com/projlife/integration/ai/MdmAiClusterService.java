package com.projlife.integration.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AGT-03 主数据查重聚类（L2-1，设计方案 §9.2 Step1）：异步批处理
 * 全量物料 → 分批（每批 40 条）调 AI-003 相似聚类 → 候选合并组落 mdm_cluster_candidate → 人工确认。
 * 简化编排：单线程分批串行（swarm 多 agent 并发为后续增强）；重启丢进度，候选落库持久。
 */
@Service
public class MdmAiClusterService {

    private static final Logger log = LoggerFactory.getLogger(MdmAiClusterService.class);
    private static final int BATCH_SIZE = 40;

    private final JdbcTemplate jdbcTemplate;
    private final AiGatewayClient gatewayClient;
    private final ObjectMapper objectMapper;
    private final String operator;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicReference<Map<String, Object>> state = new AtomicReference<>();

    public MdmAiClusterService(JdbcTemplate jdbcTemplate, AiGatewayClient gatewayClient,
                               ObjectMapper objectMapper,
                               @Value("${projlife.ai.cluster-operator:admin@demo}") String operator) {
        this.jdbcTemplate = jdbcTemplate;
        this.gatewayClient = gatewayClient;
        this.objectMapper = objectMapper;
        this.operator = operator;
    }

    /** 启动聚类（已有任务运行中则拒绝） */
    public synchronized Map<String, Object> start() {
        Map<String, Object> cur = state.get();
        if (cur != null && Boolean.TRUE.equals(cur.get("running"))) {
            throw com.projlife.common.exception.BizException.badRequest("已有聚类任务运行中，请等待完成");
        }
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("running", true);
        st.put("phase", "LOADING");
        st.put("processed", 0);
        st.put("total", 0);
        st.put("groups", 0);
        st.put("batchNo", String.valueOf(System.currentTimeMillis() / 1000));
        state.set(st);
        worker.submit(() -> run(st));
        return st;
    }

    public Map<String, Object> status() {
        Map<String, Object> cur = state.get();
        if (cur != null) {
            return cur;
        }
        Map<String, Object> idle = new LinkedHashMap<>();
        idle.put("running", false);
        idle.put("phase", "IDLE");
        return idle;
    }

    private void run(Map<String, Object> st) {
        try {
            List<Map<String, Object>> materials = jdbcTemplate.queryForList(
                    "SELECT id, material_name, spec FROM md_material WHERE deleted = 0 AND status = 'ACTIVE' "
                            + "ORDER BY id LIMIT 2000");
            st.put("total", materials.size());
            st.put("phase", "CLUSTERING");
            String batchNo = String.valueOf(st.get("batchNo"));
            int totalGroups = 0;
            for (int i = 0; i < materials.size(); i += BATCH_SIZE) {
                List<Map<String, Object>> batch = materials.subList(i, Math.min(i + BATCH_SIZE, materials.size()));
                StringBuilder sb = new StringBuilder();
                for (Map<String, Object> m : batch) {
                    sb.append(m.get("id")).append(" | ").append(m.get("material_name")).append(" | ")
                            .append(m.get("spec") == null ? "" : m.get("spec")).append("\n");
                }
                try {
                    Map<String, Object> resp = gatewayClient.call("AI-003", "mdm_material", null,
                            Map.of("materials", sb.toString()));
                    if ("SUCCESS".equals(resp.get("status"))) {
                        List<Map<String, Object>> groups = extractGroups(resp.get("data"));
                        for (Map<String, Object> g : groups) {
                            if (insertCandidate(batchNo, g)) {
                                totalGroups++;
                            }
                        }
                    }
                } catch (Exception ex) {
                    log.warn("聚类批次失败（跳过该批） from={} err={}", i, ex.getMessage());
                }
                st.put("processed", Math.min(i + BATCH_SIZE, materials.size()));
                st.put("groups", totalGroups);
            }
            st.put("phase", "DONE");
            st.put("running", false);
            log.info("物料查重聚类完成 total={} groups={}", materials.size(), totalGroups);
        } catch (Exception ex) {
            log.warn("聚类任务异常中止", ex);
            st.put("phase", "ERROR");
            st.put("error", ex.getMessage() == null ? "未知异常" : ex.getMessage());
            st.put("running", false);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractGroups(Object data) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!(data instanceof Map)) {
            return out;
        }
        Object groups = ((Map<String, Object>) data).get("groups");
        if (!(groups instanceof List)) {
            return out;
        }
        for (Object g : (List<Object>) groups) {
            if (g instanceof Map) {
                out.add((Map<String, Object>) g);
            }
        }
        return out;
    }

    private boolean insertCandidate(String batchNo, Map<String, Object> group) {
        try {
            Object members = group.get("members");
            List<Number> ids = new ArrayList<>();
            List<String> names = new ArrayList<>();
            if (members instanceof List) {
                for (Object id : (List<Object>) members) {
                    Long mid = Long.valueOf(String.valueOf(id));
                    ids.add(mid);
                    Map<String, Object> m = jdbcTemplate.queryForMap(
                            "SELECT material_name, spec FROM md_material WHERE id = ?", mid);
                    names.add(m.get("material_name") + (m.get("spec") == null ? "" : " / " + m.get("spec")));
                }
            }
            if (ids.size() < 2) {
                return false;
            }
            jdbcTemplate.update("INSERT INTO mdm_cluster_candidate (batch_no, member_ids, member_names, reason, "
                            + "confidence, status, created_by) VALUES (?, ?, ?, ?, ?, 'NEW', ?)",
                    batchNo, objectMapper.writeValueAsString(ids), objectMapper.writeValueAsString(names),
                    String.valueOf(group.getOrDefault("reason", "")),
                    group.get("confidence") == null ? null : String.valueOf(group.get("confidence")),
                    operator);
            return true;
        } catch (Exception ex) {
            log.warn("候选组落库失败（跳过） err={}", ex.getMessage());
            return false;
        }
    }

    /** 人工确认/驳回候选组（AGT-03 Step2）。
     *  R32 P2（安全 B-5）：decided_by 取当前操作人（原恒为配置 operator=admin@demo——审计不可归责）；
     *  无登录态（内部批处理确认路径理论不达）回退 operator。 */
    public int decide(Long id, boolean confirmed, String remark) {
        com.projlife.common.context.LoginUser lu = com.projlife.common.context.UserContextHolder.get();
        String decidedBy = (lu != null && lu.getUserCode() != null) ? lu.getUserCode()
                : (lu != null && lu.getUsername() != null ? lu.getUsername() : operator);
        return jdbcTemplate.update("UPDATE mdm_cluster_candidate SET status = ?, decided_by = ?, "
                        + "decided_at = NOW(), remark = ? WHERE id = ? AND status = 'NEW'",
                confirmed ? "CONFIRMED" : "REJECTED", decidedBy, remark == null ? "" : remark, id);
    }

    public List<Map<String, Object>> candidates(String status, String batchNo) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, batch_no, member_ids, member_names, reason, confidence, status, remark, "
                        + "decided_by, decided_at FROM mdm_cluster_candidate WHERE deleted = 0");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isEmpty()) {
            sql.append(" AND status = ?");
            args.add(status);
        }
        if (batchNo != null && !batchNo.isEmpty()) {
            sql.append(" AND batch_no = ?");
            args.add(batchNo);
        }
        sql.append(" ORDER BY id DESC LIMIT 500");
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    @PreDestroy
    public void shutdown() {
        worker.shutdownNow();
    }
}
