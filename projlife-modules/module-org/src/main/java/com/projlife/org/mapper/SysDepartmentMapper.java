package com.projlife.org.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.projlife.org.entity.SysDepartment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** MyBatis-Plus Mapper：SysDepartment */
@Mapper
public interface SysDepartmentMapper extends BaseMapper<SysDepartment> {

    /**
     * SEC-R27：空部门条件逻辑删——"无下级部门且无在职用户"守卫与删除在一条 UPDATE 内原子完成。
     * JOIN 写法绕开 MySQL 1093（UPDATE 自表子查询限制）；守卫口径与原 selectCount 预检一致
     * （下级不分 deleted、在职用户不分 deleted）。
     */
    @Update("UPDATE sys_department d "
            + "LEFT JOIN sys_department c ON c.parent_id = #{id} "
            + "LEFT JOIN sys_user u ON u.dept_id = #{id} AND u.status = 'ACTIVE' "
            + "SET d.deleted = 1, d.updated_at = NOW() "
            + "WHERE d.id = #{id} AND d.deleted = 0 AND c.id IS NULL AND u.id IS NULL")
    int deleteIfVacant(@Param("id") Long id);
}
