<template>
  <div>
    <div class="pl-toolbar">
      <el-button v-permission="'eng:log'" size="small" type="primary" icon="el-icon-edit-outline" @click="logDialog = true">记施工日志</el-button>
      <el-button v-permission="'eng:install'" size="small" @click="qcDialog = true">质量检查</el-button>
      <el-button v-permission="'eng:expense'" size="small" @click="issueDialog = true">现场领料</el-button>
      <span class="muted">日志提交后经 AI-009 合规检查（降级不阻塞）</span>
    </div>

    <!-- SPRINT-ORPHAN1：领料台账（此前领料后无查询/退料入口） -->
    <h4 class="muted" style="margin: 4px 0 6px">领料台账（退料累计不得超领料）</h4>
    <el-table :data="issueList" v-loading="issueLoading" size="small" border>
      <el-table-column prop="id" label="ID" width="60" />
      <el-table-column prop="projectId" label="项目" width="80" />
      <el-table-column prop="dispatchId" label="派工单" width="80" />
      <el-table-column prop="materialId" label="物料" width="90" />
      <el-table-column prop="issueQty" label="领料数" width="90" align="right" />
      <el-table-column prop="returnQty" label="已退数" width="90" align="right">
        <template slot-scope="{ row }">{{ row.returnQty == null ? '—' : row.returnQty }}</template>
      </el-table-column>
      <el-table-column prop="status" label="状态" width="100">
        <template slot-scope="{ row }">
          <pt-status-tag :value="row.status || 'ISSUED'" :dict="'ISSUED:已领用,RETURNED:已退料,PART_RETURNED:部分退料'" />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="110" fixed="right">
        <template slot-scope="{ row }">
          <el-button v-if="row.returnQty == null || Number(row.returnQty) < Number(row.issueQty)"
                     v-permission="'eng:expense'" size="mini" type="text" @click="returnIssue(row)">退料</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p class="muted" style="margin: 8px 0 0">施工日志/质检经弹窗提交后可在项目档案与整改模块跟踪闭环。</p>

    <!-- SPRINT-A：现场照片（files/upload 转正到工程域；BR-07 下载走水印合成件） -->
    <h4 class="muted" style="margin: 14px 0 6px">现场照片（档案号 P-{项目ID}；jpg/png，下载为水印合成件）</h4>
    <div class="pl-toolbar" style="margin-bottom: 8px">
      <span class="muted">项目ID</span>
      <el-input-number v-model="photoProjectId" :min="1" :controls="false" size="small" style="width: 90px" @change="loadPhotos" />
      <el-upload
        action="/api/v1/files/upload"
        name="file"
        accept=".jpg,.jpeg,.png"
        :headers="fileUploadHeaders"
        :data="{ bizType: 'ENG_SITE', bizId: String(photoProjectId || '') }"
        :show-file-list="false"
        :on-success="onPhotoUpload"
        :on-error="onPhotoError">
        <el-button v-permission="'file:upload'" size="small" type="primary" plain icon="el-icon-camera"
                   :disabled="!photoProjectId">上传照片</el-button>
      </el-upload>
    </div>
    <div v-if="photos.length" class="eng-photo-grid">
      <div v-for="p in photos" :key="p.id" class="eng-photo-item">
        <img v-if="p._url" :src="p._url" :alt="p.fileName" loading="lazy" @click="previewPhoto(p)" />
        <div v-else class="eng-photo-loading"><i class="el-icon-loading"></i></div>
        <div class="eng-photo-meta">
          <span class="eng-photo-name" :title="p.fileName">{{ p.fileName }}</span>
          <el-button type="text" size="mini" icon="el-icon-download" @click="downloadPhoto(p)">水印件</el-button>
        </div>
      </div>
    </div>
    <el-empty v-else-if="photoProjectId" description="该项目暂无现场照片" :image-size="46" />

    <!-- 日志弹窗 -->
    <el-dialog title="记施工日志（AI-009 合规检查，降级不阻塞）" :visible.sync="logDialog" width="500px">
      <el-form label-width="100px" size="small">
        <el-form-item label="派工单ID" required><el-input v-model.trim="logForm.dispatchId" /></el-form-item>
        <el-form-item label="项目ID" required><el-input v-model.trim="logForm.projectId" /></el-form-item>
        <el-form-item label="人员ID" required><el-input v-model.trim="logForm.workerId" /></el-form-item>
        <el-form-item label="天气"><el-input v-model.trim="logForm.weather" placeholder="SUNNY/RAINY/..." /></el-form-item>
        <el-form-item label="内容" required>
          <el-input v-model="logForm.content" type="textarea" :rows="3" placeholder="≥5 字；可用下方按钮 AI 润色" />
          <div style="margin-top:4px">
            <el-button size="mini" icon="el-icon-magic-stick" :loading="polishing" @click="polishDaily">AI 润色成规范日报</el-button>
          </div>
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="logDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveLog">保存</el-button>
      </div>
    </el-dialog>

    <!-- 质检弹窗 -->
    <el-dialog title="质量检查（FAIL 必填缺陷描述）" :visible.sync="qcDialog" width="480px">
      <el-form label-width="100px" size="small">
        <el-form-item label="机组ID" required><el-input v-model.trim="qcForm.unitId" /></el-form-item>
        <el-form-item label="检查项" required><el-input v-model.trim="qcForm.checkItem" /></el-form-item>
        <el-form-item label="结果" required>
          <el-radio-group v-model="qcForm.result">
            <el-radio label="PASS">合格</el-radio><el-radio label="FAIL">不合格</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="qcForm.result === 'FAIL'" label="缺陷描述" required>
          <el-input v-model="qcForm.defectDesc" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="qcDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveQc">提交</el-button>
      </div>
    </el-dialog>

    <!-- 领料弹窗 -->
    <el-dialog title="现场领料（退料累计不超领料）" :visible.sync="issueDialog" width="460px">
      <el-form label-width="100px" size="small">
        <el-form-item label="项目ID" required><el-input v-model.trim="issueForm.projectId" /></el-form-item>
        <el-form-item label="物料ID" required><el-input v-model.trim="issueForm.materialId" /></el-form-item>
        <el-form-item label="数量" required><el-input v-model.trim="issueForm.issueQty" /></el-form-item>
      </el-form>
      <div slot="footer">
        <el-button size="small" @click="issueDialog = false">取消</el-button>
        <el-button size="small" type="primary" @click="saveIssue">领用</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { showError } from '@/api/request'
import { PtStatusTag } from '@/components/pt'

export default {
  name: 'EngRecordsTab',
  components: { PtStatusTag },
  data() {
    return {
      logDialog: false, logForm: {},
      polishing: false,
      qcDialog: false, qcForm: { result: 'PASS' },
      issueDialog: false, issueForm: {},
      issueList: [], issueLoading: false,
      photos: [], photoProjectId: null
    }
  },
  computed: {
    fileUploadHeaders() {
      const token = localStorage.getItem('pl_token')
      return token ? { Authorization: 'Bearer ' + token } : {}
    }
  },
  mounted() {
    this.loadIssues()
  },
  methods: {
    saveLog() {
      http.post('/eng/records/daily-logs', this.logForm).then(body => {
        this.$notify({ title: '日志已保存（AI-009）', message: 'AI 检查结果已随日志落库（降级不阻塞）', type: 'success' })
        this.logDialog = false
      }).catch(showError)
    },
    polishDaily() {
      // AGT-13 日报润色（SEC-R28 合并：dev e5fb813 移植进拆分子组件）
      if (!this.logForm.content || this.logForm.content.trim().length < 3) {
        this.$message.warning('先写几个要点，AI 再润色成规范日报')
        return
      }
      this.polishing = true
      http.post('/ai/draft-daily', {
        points: this.logForm.content,
        weather: this.logForm.weather || '',
        project: '风电安装项目（当日日报）'
      }).then(body => {
        if (body.data.status === 'SUCCESS') {
          const d = body.data.data || {}
          this.logForm.content = d.text || d.reply || d.analysis || this.logForm.content
          this.$message.success('已按日报规范润色（请核对数字与事实）')
        } else {
          this.$message.warning('AI 润色降级：' + (body.data.reason || '引擎不可用'))
        }
      }).catch(showError).finally(() => { this.polishing = false })
    },
    saveQc() {
      http.post('/eng/records/quality-checks', this.qcForm).then(() => {
        this.$message.success('质检已记录' + (this.qcForm.result === 'FAIL' ? '，请跟进整改闭环' : ''))
        this.qcDialog = false
      }).catch(showError)
    },
    saveIssue() {
      http.post('/eng/records/material-issues', this.issueForm).then(body => {
        this.$message.success('领料已登记 id=' + body.data)
        this.issueDialog = false
        this.loadIssues()
      }).catch(showError)
    },
    loadIssues() {
      this.issueLoading = true
      http.get('/eng/records/material-issues').then(body => {
        this.issueList = body.data || []
      }).catch(showError).finally(() => { this.issueLoading = false })
    },
    /* ---------- SPRINT-A：现场照片 ---------- */
    loadPhotos() {
      if (!this.photoProjectId) { this.photos = []; return }
      http.get('/files', { params: { bizType: 'ENG_SITE', bizId: String(this.photoProjectId) } }).then(body => {
        const list = body.data || []
        // BR-07：无原文件出口——缩略图也拉水印合成件转 blob URL（现场照片量小，逐张可接受）
        list.forEach(p => { this.$set(p, '_url', '') })
        this.photos = list
        list.forEach(p => {
          http.get(`/files/${p.id}/download`, { responseType: 'blob' }).then(blob => {
            this.$set(p, '_url', URL.createObjectURL(blob))
          }).catch(() => {})
        })
      }).catch(() => {})
    },
    onPhotoUpload(resp) {
      if (resp && resp.code === 0) {
        this.$message.success('照片已上传（BR-07：下载输出水印合成件）')
        this.loadPhotos()
      } else {
        this.$message.error('上传失败: ' + (resp && resp.message || '未知'))
      }
    },
    onPhotoError(err) { showError(err) },
    previewPhoto(p) { this.downloadPhoto(p) },
    downloadPhoto(p) {
      http.get(`/files/${p.id}/download`, { responseType: 'blob' }).then(blob => {
        const url = URL.createObjectURL(blob)
        const a = document.createElement('a')
        a.href = url
        a.download = p.fileName
        a.click()
        URL.revokeObjectURL(url)
      }).catch(showError)
    },
    returnIssue(row) {
      this.$prompt('退料数量（累计不得超领料 ' + row.issueQty + '）', '现场退料 #' + row.id, {
        inputPattern: /^\d*\.?\d+$/, inputErrorMessage: '数量必须为正数'
      }).then(({ value }) => {
        http.post(`/eng/records/material-issues/${row.id}/return`, { qty: value }).then(() => {
          this.$message.success('退料已登记')
          this.loadIssues()
        }).catch(showError)
      }).catch(() => {})
    }
  }
}
</script>

<style scoped>
/* SPRINT-A：现场照片墙（缩略 3 列网格，令牌取色） */
.eng-photo-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; }
.eng-photo-item {
  border: 1px solid var(--line); border-radius: var(--r-3); overflow: hidden;
  background: var(--surface); transition: box-shadow 180ms ease, border-color 180ms ease;
}
.eng-photo-item:hover { border-color: var(--pri-300, var(--line-2)); box-shadow: var(--elev-1); }
.eng-photo-item img { display: block; width: 100%; height: 110px; object-fit: cover; cursor: zoom-in; background: var(--surface-2, var(--line)); }
.eng-photo-loading {
  height: 110px; display: flex; align-items: center; justify-content: center;
  color: var(--ink-4); font-size: 20px; background: var(--surface-2, var(--line));
}
.eng-photo-meta { display: flex; align-items: center; gap: 4px; padding: 4px 8px; }
.eng-photo-name { flex: 1; font-size: 12px; color: var(--ink-2); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
