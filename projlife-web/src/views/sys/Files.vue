<template>
  <!-- 文件管理中心（module-file FileController）：BR-07 仅水印合成件，无原文件返回 -->
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <div slot="header" class="file-head">
        <b>文件上传中心</b>
        <span class="muted">BR-07 仅输出水印合成件；无任何路径返回原文件</span>
      </div>
      <!-- R44：左上传 / 右列表两栏；列宽按内容收紧（原合计 870 宽，右栏放不下必横滚）；控件统一 32 高、表格不叠斑马纹 -->
      <div class="file-cols">
        <!-- 上传区 -->
        <div class="upload-box">
          <div class="file-sub">上传文件</div>
          <el-upload
            class="uploader"
            action="/api/v1/files/upload"
            name="file"
            :headers="uploadHeaders"
            :data="{ bizType: bizForm.bizType, bizId: bizForm.bizId }"
            :show-file-list="false"
            :before-upload="beforeUpload"
            :on-success="onUploadSuccess"
            :on-error="onUploadError"
            drag>
            <pt-icon name="upload" :size="36" class="file-upload-ico" />
            <div class="el-upload__text">拖拽文件到此处，或 <em>点击上传</em></div>
          </el-upload>
          <div class="pl-toolbar file-upload-meta">
            <el-select v-model="bizForm.bizType" style="width: 130px">
              <el-option value="COMMON" label="通用" />
              <el-option value="CONTRACT" label="合同附件" />
              <el-option value="PROJECT" label="项目交付物" />
              <el-option value="QC" label="质量报告" />
              <el-option value="FILING" label="建档资料" />
            </el-select>
            <el-input v-model.trim="bizForm.bizId" placeholder="业务单号（选填）" style="width: 130px" />
          </div>
        </div>
        <!-- 列表区 -->
        <div class="list-box">
          <div class="file-sub">最近上传（按业务类型筛选）</div>
          <div class="pl-toolbar">
            <el-select v-model="listBizType" style="width: 130px" clearable placeholder="业务类型">
              <el-option value="COMMON" label="通用" />
              <el-option value="CONTRACT" label="合同附件" />
              <el-option value="PROJECT" label="项目交付物" />
              <el-option value="QC" label="质量报告" />
              <el-option value="FILING" label="建档资料" />
            </el-select>
            <el-input v-model.trim="listBizId" placeholder="业务单号" style="width: 150px" clearable />
            <el-button type="primary" @click="loadList"><pt-icon name="search" :size="14" />查询</el-button>
          </div>
          <el-table :data="files" size="small" v-loading="listLoading" max-height="320">
            <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip>
              <template slot-scope="{ row }">
                <el-link type="primary" @click="download(row)">{{ row.fileName }}</el-link>
              </template>
            </el-table-column>
            <el-table-column prop="fileSize" label="大小" width="84" align="right">
              <template slot-scope="{ row }">{{ formatSize(row.fileSize) }}</template>
            </el-table-column>
            <el-table-column prop="bizType" label="类型" width="88" />
            <el-table-column prop="bizId" label="业务号" width="100" show-overflow-tooltip />
            <el-table-column prop="uploaderId" label="上传者" width="80" />
            <el-table-column prop="createdAt" label="上传时间" width="158" />
            <el-table-column label="操作" width="76">
              <template slot-scope="{ row }">
                <el-button v-permission="'file:download'" size="mini" type="text" @click="download(row)">下载</el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script>
import http, { showError } from '@/api/request'

export default {
  name: 'SysFiles',
  data() {
    return {
      bizForm: { bizType: 'COMMON', bizId: '' },
      listBizType: '', listBizId: '',
      files: [], listLoading: false
    }
  },
  computed: {
    uploadHeaders() {
      const token = localStorage.getItem('pl_token')
      return token ? { Authorization: 'Bearer ' + token } : {}
    }
  },
  methods: {
    beforeUpload(file) {
      if (file.size && file.size > 50 * 1024 * 1024) {
        this.$message.warning('单文件 ≤ 50MB')
        return false
      }
      return true
    },
    onUploadSuccess(resp) {
      if (resp && resp.code === 0) {
        this.$message.success('上传成功')
        // 刷新列表（如果已选 bizType + bizId）
        if (this.listBizType) this.loadList()
      } else {
        this.$message.error('上传失败: ' + (resp && resp.message || '未知'))
      }
    },
    onUploadError() { this.$message.error('上传失败（网络或鉴权异常）') },
    loadList() {
      if (!this.listBizType) { this.$message.info('请先选择业务类型'); return }
      if (!this.listBizId) { this.$message.info('请输入业务单号'); return }
      this.listLoading = true
      http.get('/files', { params: { bizType: this.listBizType, bizId: this.listBizId } })
        .then(body => { this.files = body.data || [] }).catch(showError).finally(() => { this.listLoading = false })
    },
    download(row) {
      // 走 axios 携带 Authorization（拦截器注入 token）；响应为水印合成件二进制
      http.get(`/files/${row.id}/download`, { responseType: 'blob' }).then(blob => {
        const url = URL.createObjectURL(blob)
        const a = document.createElement('a')
        a.href = url
        a.download = row.fileName || ('file-' + row.id)
        document.body.appendChild(a); a.click(); document.body.removeChild(a)
        URL.revokeObjectURL(url)
      }).catch(showError)
    },
    formatSize(bytes) {
      if (!bytes) return '—'
      if (bytes < 1024) return bytes + 'B'
      if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + 'K'
      return (bytes / 1024 / 1024).toFixed(2) + 'M'
    }
  }
}
</script>

<style scoped>
.file-head { display: flex; align-items: center; gap: 12px; }
.file-cols { display: flex; gap: 24px; align-items: flex-start; }
.upload-box { width: 300px; flex: none; }
.list-box { flex: 1; min-width: 0; }
/* 栏内小标题：与卡片头同字重、同字阶 */
.file-sub { margin-bottom: 8px; font-size: var(--text-base); font-weight: var(--fw-semibold); line-height: 24px; color: var(--ink); }
.uploader { width: 100%; }
.uploader ::v-deep .el-upload-dragger { width: 100%; }   /* Element 固定 360 宽，这里随栏宽 */
.file-upload-ico { margin-bottom: 10px; color: var(--pri-400); }
.file-upload-meta { flex-wrap: nowrap; margin-bottom: 0; }
.muted { color: var(--ink-3); font-size: 12px; }
</style>
