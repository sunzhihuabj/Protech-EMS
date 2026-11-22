package com.projlife.contract.access;

import com.projlife.common.context.UserContextHolder;
import com.projlife.contract.entity.CtContract;
import com.projlife.contract.mapper.CtContractMapper;
import com.projlife.file.access.AttachmentAccessValidator;
import com.projlife.security.auth.DataScopeGuard;
import org.springframework.stereotype.Component;

/**
 * 合同附件横向读面校验（R32 专家评审 B-7 落地）：bizType=CONTRACT 的附件
 * 走合同归属数据范围守卫（SELF/DEPT 档非属主/范围外即拒），与合同详情 assertVisible 同口径。
 * file:download 为全员功能权限，数据级防线由此 SPI 实现承担。
 */
@Component
public class ContractAttachmentAccessValidator implements AttachmentAccessValidator {

    private final CtContractMapper contractMapper;
    private final DataScopeGuard dataScopeGuard;

    public ContractAttachmentAccessValidator(CtContractMapper contractMapper, DataScopeGuard dataScopeGuard) {
        this.contractMapper = contractMapper;
        this.dataScopeGuard = dataScopeGuard;
    }

    @Override
    public boolean supports(String bizType) {
        return "CONTRACT".equals(bizType);
    }

    @Override
    public boolean canRead(String bizType, String bizId) {
        try {
            Long id = Long.valueOf(bizId);
            CtContract contract = contractMapper.selectById(id);
            if (contract == null) {
                return false;
            }
            dataScopeGuard.checkByOwner(contract.getCreatedBy());
            return true;
        } catch (NumberFormatException ex) {
            return false;
        } catch (Exception ex) {
            // 数据范围守卫拒绝（SELF/DEPT 档越界）→ 不可读
            return false;
        }
    }
}
