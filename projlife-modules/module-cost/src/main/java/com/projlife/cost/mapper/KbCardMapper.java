package com.projlife.cost.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.projlife.cost.entity.KbCard;
import com.projlife.cost.vo.KbRedLightVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** MyBatis-Plus Mapper：KbCard */
@Mapper
public interface KbCardMapper extends BaseMapper<KbCard> {

    /**
     * 红灯卡聚合查询（R45，docs/KB-REDLIGHT-ROLES.md §一 可见范围口径）：
     * JOIN 板（影响业务环节/板归属部门）与责任人（姓名/部门），条件值全部 #{} 参数化
     *（沿用 SysUserMapper.selectUserPage 先例——wrapper 片段占位非注入面）。
     * scopeSelf=true（SELF/PROJECT 档）→ 仅本人名下或本人创建；deptIds 非空（DEPT/DEPT_SUB 档）→ 责任人部门限定。
     */
    @Select("<script>" +
            "SELECT c.id, c.card_no AS bizKey, c.board_id AS boardId, b.board_name AS boardName," +
            " c.title, c.status, c.block_reason AS reason, c.biz_type AS bizType, c.biz_no AS bizNo," +
            " c.owner_id AS ownerId, u.real_name AS ownerName, u.dept_id AS ownerDeptId," +
            " c.promise_date AS promiseDate, c.next_followup_at AS nextFollowupAt," +
            " c.updated_at AS updatedAt, c.created_by AS createdBy" +
            " FROM kb_card c" +
            " LEFT JOIN kb_board b ON b.id = c.board_id AND b.deleted = 0" +
            " LEFT JOIN sys_user u ON u.id = c.owner_id" +
            " WHERE c.deleted = 0 AND c.status IN ('BLOCKED', 'ESCALATED')" +
            " <if test='boardId != null'> AND c.board_id = #{boardId}</if>" +
            " <if test='scopeSelf'> AND (c.owner_id = #{uid} OR c.created_by = #{ucode})</if>" +
            " <if test='deptIds != null'> AND EXISTS (SELECT 1 FROM sys_user ou" +
            "   WHERE ou.id = c.owner_id AND ou.dept_id IN" +
            "   <foreach item='d' collection='deptIds' open='(' separator=',' close=')'>#{d}</foreach>)</if>" +
            " ORDER BY c.updated_at DESC" +
            "</script>")
    List<KbRedLightVO> selectRedCards(@Param("boardId") Long boardId,
                                      @Param("scopeSelf") boolean scopeSelf,
                                      @Param("uid") Long uid,
                                      @Param("ucode") String ucode,
                                      @Param("deptIds") List<Long> deptIds);
}
