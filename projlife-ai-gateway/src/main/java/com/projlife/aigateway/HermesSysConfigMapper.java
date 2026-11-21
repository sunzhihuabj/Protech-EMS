package com.projlife.aigateway;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 网关读主库 sys_config（同库共享）：Hermes 运行参数热加载。
 */
@Mapper
public interface HermesSysConfigMapper {

    @Select("SELECT config_value FROM sys_config WHERE config_key = #{key} AND deleted = 0 LIMIT 1")
    String selectValueByKey(String key);
}
