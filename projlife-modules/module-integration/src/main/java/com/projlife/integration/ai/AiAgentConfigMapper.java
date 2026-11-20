package com.projlife.integration.ai;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * Agent 配置存取（sys_config 复用，V25 种子 ai.agent.hermes）：主应用面板读写，网关 30s 缓存热加载。
 */
@Mapper
public interface AiAgentConfigMapper {

    @Select("SELECT config_value FROM sys_config WHERE config_key = #{key} AND deleted = 0 LIMIT 1")
    String selectValueByKey(String key);

    @Update("UPDATE sys_config SET config_value = #{value}, updated_by = 'agent-panel', updated_at = NOW() "
            + "WHERE config_key = #{key} AND deleted = 0")
    int updateValue(String key, String value);

    @Insert("INSERT INTO sys_config (config_key, config_value, config_group, remark, created_by) "
            + "VALUES (#{key}, #{value}, 'ai', 'Hermes Agent 引擎参数（AI 面板可改）', 'agent-panel')")
    int insertValue(String key, String value);
}
