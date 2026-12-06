package com.projlife.org.dto;

import javax.validation.constraints.Size;

/** 个人偏好入参（R21 P0-2.3 三元漫游）：历史=纯主题键（键范围以 AuthService.saveTheme 白名单为准）或空串；
 *  新=JSON {"theme","mode","density"}。格式与白名单校验在 AuthService.saveTheme（@Pattern 无法表达双格式）。 */
public class ThemeReq {

    @Size(max = 120, message = "偏好串超长")
    public String themeCode;
}
