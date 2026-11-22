package com.projlife.api;

import com.projlife.common.context.LoginUser;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.org.entity.SysApproval;
import com.projlife.org.entity.SysApprovalNode;
import com.projlife.org.mapper.SysApprovalMapper;
import com.projlife.org.mapper.SysApprovalNodeMapper;
import com.projlife.org.service.ApprovalService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S37 审批流引擎进程内单测（整改批次 C，专家评审 P1）：
 *  ①submit 两级链（节点 1 PENDING / 节点 2 WAITING）；
 *  ②非节点审批人 approve → 403/2002（mustBeNodeApprover 守卫，防越权代批）；
 *  ③审批人通过节点 1 → currentNode=2 + 节点 2 激活 PENDING（E-R8 原子推进）；
 *  ④reject 驳回理由 ≥10 字 + 全链 REJECTED；
 *  ⑤addSign 仅 PENDING 守卫（REJECTED 单拒加签；PENDING 单加签插序正确）。
 *  登录态经 UserContextHolder.set 构造（S31 asUser 范式），用后必清防泄漏；
 *  不经 HTTP 层，@RequirePermission 切面照常生效（登录态须携带 sys:approval:act）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class S37ApprovalServiceTest {

    /** 审批动作权限码（非内置权限，切面实查 LoginUser.permissions） */
    private static final String ACT = "sys:approval:act";
    /** 链上人员：提交人 2（E0002）/ 节点 1 审批人 4（E0004）/ 节点 2 审批人 1（E0001） */
    private static final long SUBMITTER = 2L;
    private static final long NODE1_APPROVER = 4L;
    private static final long NODE2_APPROVER = 1L;
    private static final long OUTSIDER = 2L;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private SysApprovalMapper approvalMapper;

    @Autowired
    private SysApprovalNodeMapper nodeMapper;

    private final List<Long> approvalIds = new CopyOnWriteArrayList<>();
    private Long chainApprovalId;
    private Long node1Id;
    private Long node2Id;

    /** 进程内直测：临时写入登录上下文并执行，用完必清（S31:260 asUser 范式，防泄漏影响后续用例） */
    private void asUser(long userId, String userCode, Runnable task) {
        LoginUser user = new LoginUser();
        user.setUserId(userId);
        user.setUserCode(userCode);
        user.setUsername(userCode);
        // @RequirePermission("sys:approval:act") 切面走 UserContextHolder → 权限码须随身携带
        user.setPermissions(Set.of(ACT));
        UserContextHolder.set(user);
        try {
            task.run();
        } finally {
            UserContextHolder.clear();
        }
    }

    /** asUser + 断言抛 BizException 指定错误码（403/2002、409/4001、400/1001 等） */
    private BizException assertBizCode(long userId, String userCode, int expectedCode,
                                       String expectedMessagePart, Supplier<?> call) {
        final BizException[] caught = new BizException[1];
        asUser(userId, userCode, () -> {
            try {
                call.get();
            } catch (BizException ex) {
                caught[0] = ex;
                return;
            }
            throw new AssertionError("应抛 BizException(" + expectedCode + ") 却正常返回");
        });
        BizException ex = caught[0];
        assertNotNull(ex, "应抛 BizException(" + expectedCode + ")");
        assertEquals(expectedCode, ex.getCode(), "错误码回读");
        assertTrue(ex.getMessage().contains(expectedMessagePart),
                "文案须含「" + expectedMessagePart + "」： " + ex.getMessage());
        return ex;
    }

    @Test
    @Order(1)
    @DisplayName("S37-① submit 两级链：整单 PENDING/currentNode=1，节点 1 PENDING、节点 2 WAITING")
    void submitTwoLevelChain() {
        asUser(SUBMITTER, "E0002", () -> {
            SysApproval approval = approvalService.submit("S37_UNIT", 980361L,
                    "S37 审批引擎单测目标单", List.of(new long[]{0, NODE1_APPROVER}, new long[]{0, NODE2_APPROVER}));
            assertNotNull(approval.getId(), "审批实例必须落库");
            chainApprovalId = approval.getId();
            approvalIds.add(chainApprovalId);
            assertNotNull(approval.getApprovalNo(), "审批编号（编码引擎取号）必返");
            assertTrue(approval.getApprovalNo().startsWith("AP-"), "编号前缀 AP-，实际 " + approval.getApprovalNo());
            assertEquals("PENDING", approval.getStatus(), "整单初始态 PENDING");
            assertEquals(1, approval.getCurrentNode(), "currentNode 初始为 1");
            assertEquals(2, approval.getTotalNodes(), "两级链 totalNodes=2");
        });

        List<SysApprovalNode> nodes = approvalService.nodesOf(chainApprovalId);
        assertEquals(2, nodes.size(), "两级链两个节点");
        SysApprovalNode n1 = nodes.get(0);
        SysApprovalNode n2 = nodes.get(1);
        node1Id = n1.getId();
        node2Id = n2.getId();
        assertEquals(1, n1.getNodeSeq(), "节点 1 序");
        assertEquals(NODE1_APPROVER, n1.getApproverId(), "节点 1 审批人回读");
        assertEquals("PENDING", n1.getStatus(), "当前节点 PENDING");
        assertEquals(2, n2.getNodeSeq(), "节点 2 序");
        assertEquals(NODE2_APPROVER, n2.getApproverId(), "节点 2 审批人回读");
        assertEquals("WAITING", n2.getStatus(), "后续节点 WAITING");
    }

    @Test
    @Order(2)
    @DisplayName("S37-② 守卫：非节点审批人 approve → 403/2002；非当前节点（WAITING）approve → 409/4001")
    void approveGuard() {
        // mustBeNodeApprover：uid=2 不在节点 1 审批人位 → FORBIDDEN 2002（防越权代批）
        assertBizCode(OUTSIDER, "E0002", ErrorCode.FORBIDDEN, "仅该节点审批人本人可操作",
                () -> approvalService.approve(node1Id, "越权代批"));

        // mustBeCurrentPending：节点 2 审批人越序批 WAITING 节点 → CONFLICT 4001
        assertBizCode(NODE2_APPROVER, "E0001", ErrorCode.CONFLICT, "该节点已处理",
                () -> approvalService.approve(node2Id, "越序审批"));

        // 守卫拒绝后状态不动：节点 1 仍 PENDING
        assertEquals("PENDING", nodeMapper.selectById(node1Id).getStatus(), "被拒操作不得改变节点状态");
    }

    @Test
    @Order(3)
    @DisplayName("S37-③ 节点 1 审批人通过 → 节点 APPROVED + currentNode=2 + 节点 2 激活 PENDING")
    void approveNodeOne() {
        asUser(NODE1_APPROVER, "E0004", () -> {
            SysApprovalNode acted = approvalService.approve(node1Id, "同意（S37 引擎单测）");
            assertEquals("APPROVED", acted.getStatus(), "节点 1 处理态 APPROVED");
            assertNotNull(acted.getActedAt(), "处理时间留痕");
            assertEquals("同意（S37 引擎单测）", acted.getComment(), "审批意见留痕");
        });

        // 回读：currentNode 推进到 2，节点 2 WAITING→PENDING
        SysApproval after = approvalMapper.selectById(chainApprovalId);
        assertEquals(2, after.getCurrentNode(), "currentNode 必须推进到 2");
        assertEquals("PENDING", after.getStatus(), "整单仍 PENDING（未到末节点）");
        List<SysApprovalNode> nodes = approvalService.nodesOf(chainApprovalId);
        assertEquals("APPROVED", nodes.get(0).getStatus(), "节点 1 回读 APPROVED");
        assertEquals("PENDING", nodes.get(1).getStatus(), "节点 2 已激活 PENDING");
    }

    @Test
    @Order(4)
    @DisplayName("S37-④ reject：理由 <10 字被拒 → ≥10 字驳回全链 REJECTED")
    void rejectWholeChain() {
        // FR-CT-14：驳回理由须 ≥10 字
        assertBizCode(NODE2_APPROVER, "E0001", ErrorCode.PARAM_INVALID, "驳回理由须 ≥10 字",
                () -> approvalService.reject(node2Id, "不同意"));

        // 合规理由 → 节点 REJECTED + 整单 REJECTED
        asUser(NODE2_APPROVER, "E0001", () -> {
            SysApprovalNode acted = approvalService.reject(node2Id, "付款条款超出授权范围，退回重谈（S37）");
            assertEquals("REJECTED", acted.getStatus(), "节点 2 处理态 REJECTED");
        });

        SysApproval after = approvalMapper.selectById(chainApprovalId);
        assertEquals("REJECTED", after.getStatus(), "驳回后整单 REJECTED");
        List<SysApprovalNode> nodes = approvalService.nodesOf(chainApprovalId);
        assertEquals("APPROVED", nodes.get(0).getStatus(), "节点 1 保持已通过");
        assertEquals("REJECTED", nodes.get(1).getStatus(), "节点 2 回读 REJECTED");

        // 已处理节点再操作 → CONFLICT（mustBeCurrentPending）
        assertBizCode(NODE2_APPROVER, "E0001", ErrorCode.CONFLICT, "该节点已处理",
                () -> approvalService.reject(node2Id, "重复驳回同一节点（S37 守卫验证）"));
    }

    @Test
    @Order(5)
    @DisplayName("S37-⑤ addSign 守卫：REJECTED 单拒加签；PENDING 单加签插序正确（后续节点序号 +1）")
    void addSignOnlyPending() {
        // 整单已 REJECTED → 仅进行中的审批可加签
        assertBizCode(NODE1_APPROVER, "E0004", ErrorCode.PARAM_INVALID, "仅进行中的审批可加签",
                () -> approvalService.addSign(chainApprovalId, NODE1_APPROVER));

        // 新起一单 PENDING 加签：节点 2 后插入加签人节点，原节点 2 顺延为 3
        asUser(SUBMITTER, "E0002", () -> {
            SysApproval approval = approvalService.submit("S37_UNIT", 980362L,
                    "S37 加签单测目标单", List.of(new long[]{0, NODE1_APPROVER}, new long[]{0, NODE2_APPROVER}));
            approvalIds.add(approval.getId());

            SysApprovalNode added = approvalService.addSign(approval.getId(), NODE1_APPROVER);
            assertEquals("加签", added.getNodeName(), "加签节点标记");
            assertEquals(2, added.getNodeSeq(), "加签节点插在 currentNode+1=2 位");
            assertEquals("PENDING", added.getStatus(), "加签节点即待办");
            assertEquals(NODE1_APPROVER, added.getApproverId(), "加签人回读");

            SysApproval after = approvalMapper.selectById(approval.getId());
            assertEquals(3, after.getTotalNodes(), "totalNodes 2→3");
            List<SysApprovalNode> nodes = approvalService.nodesOf(approval.getId());
            assertEquals(3, nodes.size(), "加签后三节点");
            assertEquals("PENDING", nodes.get(0).getStatus(), "节点 1 仍 PENDING");
            assertEquals("PENDING", nodes.get(1).getStatus(), "加签节点 PENDING");
            assertEquals("WAITING", nodes.get(2).getStatus(), "原节点 2 顺延后仍 WAITING");
            assertEquals(NODE2_APPROVER, nodes.get(2).getApproverId(), "原节点 2 审批人不变");
        });
    }

    /** 清理回归数据（节点 → 审批实例，S32 同款清理口径） */
    @AfterAll
    void cleanup() {
        for (Long approvalId : approvalIds) {
            nodeMapper.delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SysApprovalNode>()
                    .eq(SysApprovalNode::getApprovalId, approvalId));
            approvalMapper.deleteById(approvalId);
        }
        approvalIds.clear();
    }
}
