<template>
  <!-- 红灯预警全链路详情抽屉（R45，docs/KB-REDLIGHT-ROLES.md §四/§五）：
       触发原因 / 影响环节 / 责任人 / 关联单据 / 预计闭环 / 滞留 / 进度时间线 / 协同记录 / 六类责任人操作。
       visible 走计算属性代理（读 prop、写 emit）——.sync 直改 prop 会触发 Vue「prop 被直接修改」警告（运行态实测踩坑） -->
  <el-drawer :visible="drawerVisible" :title="drawerTitle" size="620px" :wrapperClosable="true"
             :close-on-press-escape="true" @closed="onClosed">
    <div v-if="row" class="rd-body">
      <!-- ① 全链路字段 -->
      <div class="rd-section">
        <div class="rd-section-title">预警全链路信息</div>
        <div class="rd-grid">
          <div class="rd-item"><span class="rd-k">触发原因</span><span class="rd-v">{{ row.reason || '—' }}</span></div>
          <div class="rd-item"><span class="rd-k">影响业务环节</span><span class="rd-v">{{ row.boardName || '—' }}</span></div>
          <div class="rd-item"><span class="rd-k">责任人</span><span class="rd-v">{{ row.ownerName || '—' }}</span></div>
          <div class="rd-item">
            <span class="rd-k">关联业务单据</span>
            <span class="rd-v">
              <template v-if="row.bizNo">{{ row.bizType }} {{ row.bizNo }}</template>
              <template v-else>未关联（可在下方操作补录）</template>
            </span>
          </div>
          <div class="rd-item">
            <span class="rd-k">预计闭环时间</span>
            <span class="rd-v">
              {{ row.promiseDate || '—' }}
              <el-tag v-if="overdue > 0" size="mini" type="danger" class="rd-tag">已逾期 {{ overdue }} 天</el-tag>
            </span>
          </div>
          <div class="rd-item">
            <span class="rd-k">滞留天数</span><span class="rd-v">{{ row.staleDays || 0 }} 天</span>
          </div>
          <div class="rd-item">
            <span class="rd-k">跟进提醒</span>
            <span class="rd-v">{{ row.nextFollowupAt || '未设置' }}</span>
          </div>
          <div class="rd-item">
            <span class="rd-k">处理进度</span>
            <span class="rd-v">
              {{ severityLabel }} · {{ statusLabel }}
              <template v-if="row.lastAction"> · 最近：{{ row.lastAction }}<template v-if="row.lastRemark">（{{ row.lastRemark }}）</template></template>
            </span>
          </div>
          <div class="rd-item" v-if="row.type === 'METRIC'">
            <span class="rd-k">指标口径</span>
            <span class="rd-v">{{ row.bizKey }} · 当前 {{ row.metricValue }} / 目标 {{ row.metricTarget }}（{{ row.period }} 期）</span>
          </div>
        </div>
      </div>

      <!-- ② 处理进度时间线（仅卡片型有流转日志；指标型无） -->
      <div class="rd-section" v-if="row.type === 'CARD'">
        <div class="rd-section-title">处理进度时间线</div>
        <el-timeline v-if="logs.length" class="rd-timeline">
          <el-timeline-item v-for="log in logs" :key="log.id" :timestamp="log.createdAt" :type="log.toStatus === 'DONE' ? 'success' : 'danger'">
            <b>{{ log.action }}</b><template v-if="log.remark"> — {{ log.remark }}</template>
          </el-timeline-item>
        </el-timeline>
        <div v-else class="rd-empty">暂无流转记录</div>
      </div>

      <!-- ③ 跨部门协同记录 -->
      <div class="rd-section" v-if="row.type === 'CARD'">
        <div class="rd-section-title">跨部门协同申请</div>
        <div v-for="c in coops" :key="c.id" class="rd-coop">
          <span class="rd-coop-msg">{{ coopTypeLabel(c.requestType) }}：{{ c.message }}</span>
          <pt-status-tag :value="c.status" :dict="KB_COOP_STATUS" />
          <el-button v-if="c.status === 'PENDING'" size="mini" type="text" @click="respond(c, true)">受理</el-button>
          <el-button v-if="c.status === 'PENDING'" size="mini" type="text" class="rd-danger-btn" @click="respond(c, false)">婉拒</el-button>
          <div v-if="c.respondMessage" class="rd-coop-reply">回执：{{ c.respondMessage }}</div>
        </div>
        <div v-if="!coops.length" class="rd-empty">暂无协同申请</div>
      </div>

      <!-- ④ 责任人操作区（功能权限 kb:card:manage，与既有卡片操作同权） -->
      <div class="rd-section" v-if="row.type === 'CARD'" v-permission="'kb:card:manage'">
        <div class="rd-section-title">处理操作</div>
        <div class="rd-form">
          <div class="rd-form-row"><label>更新进度</label>
            <el-input v-model="forms.progress" size="small" placeholder="说明当前处理进展（≥2 字）" style="flex: 1" />
            <el-button size="small" type="primary" :disabled="forms.progress.trim().length < 2" @click="doProgress">提交</el-button>
          </div>
          <div class="rd-form-row"><label>调整闭环日</label>
            <el-date-picker v-model="forms.replanDate" type="date" value-format="yyyy-MM-dd" size="small" style="width: 150px" />
            <el-input v-model="forms.replanNote" size="small" placeholder="调整原因（选填）" style="flex: 1" />
            <el-button size="small" :disabled="!forms.replanDate" @click="doReplan">提交</el-button>
          </div>
          <div class="rd-form-row"><label>关联单据</label>
            <el-select v-model="forms.bizType" size="small" style="width: 130px">
              <el-option value="CONTRACT" label="合同" /><el-option value="PO" label="采购单" />
              <el-option value="MO" label="生产单" /><el-option value="PROJECT" label="项目" />
            </el-select>
            <el-input v-model="forms.bizNo" size="small" placeholder="单据编号" style="flex: 1" />
            <el-button size="small" :disabled="!forms.bizType || !forms.bizNo" @click="doLink">提交</el-button>
          </div>
          <div class="rd-form-row"><label>跟进提醒</label>
            <el-date-picker v-model="forms.followupAt" type="datetime" size="small"
                            value-format="yyyy-MM-dd HH:mm:ss" format="yyyy-MM-dd HH:mm"
                            style="width: 190px" />
            <el-button size="small" :disabled="!forms.followupAt" @click="doFollowup">设置</el-button>
          </div>
          <div class="rd-form-row"><label>三问闭环</label>
            <div class="rd-threeq">
              <el-input v-model="forms.where" type="textarea" :rows="2" size="small" placeholder="卡在哪" />
              <div class="rd-threeq-row">
                <el-input v-model="forms.who" size="small" placeholder="谁解决" style="flex: 1" />
                <el-date-picker v-model="forms.when" type="date" value-format="yyyy-MM-dd" size="small"
                                placeholder="何时解决" style="width: 150px" />
              </div>
              <el-button size="small" type="success"
                         :disabled="!forms.where || !forms.who || !forms.when" @click="doClose">提交并闭环</el-button>
            </div>
          </div>
          <div class="rd-form-row"><label>跨部门协同</label>
            <div class="rd-threeq">
              <div class="rd-threeq-row">
                <el-select v-model="coop.toDeptId" size="small" filterable placeholder="目标部门" style="flex: 1">
                  <el-option v-for="d in deptOptions" :key="d.id" :value="d.id" :label="d.label" />
                </el-select>
                <el-select v-model="coop.requestType" size="small" style="width: 130px">
                  <el-option v-for="t in coopTypeOptions" :key="t.value" :value="t.value" :label="t.label" />
                </el-select>
              </div>
              <el-input v-model="coop.message" type="textarea" :rows="2" size="small"
                        placeholder="申请说明（≥5 字，目标部门将收到站内通知）" />
              <el-button size="small" type="primary"
                         :disabled="!coop.toDeptId || coop.message.trim().length < 5" @click="doCooperate">发起申请</el-button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<script>
import http, { showError } from '@/api/request'
import { PtStatusTag } from '@/components/pt'
import { KB_COOP_STATUS, KB_COOP_TYPE, dictOptions, dictLabel } from '@/dicts/common'

/** 部门树节点 → 扁平下拉（/org/depts/tree 节点键为 deptName；父链前缀防同名歧义） */
function flattenDepts(nodes, prefix, out) {
  (nodes || []).forEach(n => {
    const label = n.deptName || n.label || n.name || ('#' + n.id)
    const full = prefix ? prefix + ' / ' + label : label
    out.push({ id: n.id, label: full })
    flattenDepts(n.children, full, out)
  })
  return out
}

export default {
  name: 'RedDetailDrawer',
  components: { PtStatusTag },
  props: {
    /** 红灯行（KbRedLightVO）；type=METRIC 时无操作区（指标无单卡处理动作） */
    row: { type: Object, default: null },
    visible: { type: Boolean, default: false }
  },
  data() {
    return {
      KB_COOP_STATUS,
      logs: [], coops: [], deptOptions: [],
      // Vue2 模板不解析模块导入：dictLabel 必须挂 methods（R34/R44 教训 + verify-spec 第 8 项门禁）
      coopTypeOptions: dictOptions(KB_COOP_TYPE),
      forms: { progress: '', replanDate: null, replanNote: '', bizType: null, bizNo: '', followupAt: null,
        where: '', who: '', when: '' },
      coop: { toDeptId: null, requestType: 'SUPPORT', message: '' }
    }
  },
  computed: {
    /** visible 计算属性代理：el-drawer 的 update:visible 事件经 setter 转发父组件，避免直改 prop */
    drawerVisible: {
      get() { return this.visible },
      set(v) { this.$emit('update:visible', v) }
    },
    drawerTitle() {
      return this.row ? (this.row.type === 'CARD' ? '红灯详情 · ' + this.row.bizKey : '指标红灯 · ' + this.row.bizKey) : '红灯详情'
    },
    overdue() {
      return this.row && this.row.overdueDays ? Number(this.row.overdueDays) : 0
    },
    severityLabel() {
      const map = { CRITICAL: '危急', HIGH: '高', MEDIUM: '关注' }
      return map[this.row && this.row.severity] || this.row && this.row.severity || '—'
    },
    statusLabel() {
      if (!this.row) return '—'
      if (this.row.type === 'METRIC') {
        return { RED: '红灯', YELLOW: '黄灯' }[this.row.status] || this.row.status
      }
      return { BLOCKED: '阻塞', ESCALATED: '已升级', TODO: '待办', DOING: '进行中', DONE: '已闭环' }[this.row.status] || this.row.status
    }
  },
  watch: {
    visible(v) {
      if (v && this.row && this.row.type === 'CARD') {
        this.loadLogs()
        this.loadCoops()
        this.loadDepts()
      }
    },
    row() {
      this.forms = { progress: '', replanDate: null, replanNote: '', bizType: null, bizNo: '', followupAt: null,
        where: '', who: '', when: '' }
      this.coop = { toDeptId: null, requestType: 'SUPPORT', message: '' }
    }
  },
  methods: {
    dictLabel,
    coopTypeLabel(type) {
      return dictLabel(KB_COOP_TYPE, type)
    },
    loadLogs() {
      http.get('/kb/cards/' + this.row.id + '/logs').then(body => { this.logs = body.data || [] }).catch(showError)
    },
    loadCoops() {
      http.get('/kb/cards/' + this.row.id + '/cooperations').then(body => { this.coops = body.data || [] }).catch(showError)
    },
    loadDepts() {
      http.get('/org/depts/tree').then(body => { this.deptOptions = flattenDepts(body.data || [], '', []) }).catch(() => {})
    },
    /** 所有写操作成功后的统一动作：刷新数据 + 通知父组件刷新列表/统计 */
    afterWrite(msg) {
      this.$message.success(msg)
      this.loadLogs()
      this.loadCoops()
      this.$emit('refresh')
    },
    doProgress() {
      http.post('/kb/cards/' + this.row.id + '/progress', { note: this.forms.progress.trim() })
        .then(() => { this.forms.progress = ''; this.afterWrite('进度已更新') }).catch(showError)
    },
    doReplan() {
      http.post('/kb/cards/' + this.row.id + '/replan',
        { promiseDate: this.forms.replanDate, note: this.forms.replanNote })
        .then(() => { this.afterWrite('预计闭环日已调整') }).catch(showError)
    },
    doLink() {
      http.post('/kb/cards/' + this.row.id + '/link', { bizType: this.forms.bizType, bizNo: this.forms.bizNo })
        .then(() => { this.afterWrite('关联单据已登记') }).catch(showError)
    },
    doFollowup() {
      http.post('/kb/cards/' + this.row.id + '/followup', { nextFollowupAt: this.forms.followupAt })
        .then(() => { this.afterWrite('跟进提醒已设置（到期将通知责任人）') }).catch(showError)
    },
    doClose() {
      const solution = '卡在哪：' + this.forms.where + '｜谁解决：' + this.forms.who + '｜何时解决：' + this.forms.when
      http.post('/kb/cards/' + this.row.id + '/close', { solution })
        .then(() => { this.afterWrite('三问过堂完成，卡片已闭环') }).catch(showError)
    },
    doCooperate() {
      http.post('/kb/cards/' + this.row.id + '/cooperations',
        { toDeptId: this.coop.toDeptId, requestType: this.coop.requestType, message: this.coop.message.trim() })
        .then(() => { this.coop.message = ''; this.afterWrite('协同申请已发起，目标部门已收到通知') }).catch(showError)
    },
    respond(c, accept) {
      http.post('/kb/cooperations/' + c.id + '/respond', { accept, respondMessage: '' })
        .then(() => { this.afterWrite(accept ? '已受理' : '已婉拒') }).catch(showError)
    },
    onClosed() {
      this.logs = []
      this.coops = []
    }
  }
}
</script>

<style scoped>
.rd-body { padding: 0 4px; }
.rd-section { margin-bottom: 18px; }
.rd-section-title { font-size: var(--text-sm, 13px); font-weight: var(--fw-semibold, 600); color: var(--ink, #333);
  margin-bottom: 10px; padding-left: 8px; border-left: 3px solid var(--danger, #C0392B); line-height: 18px; }
.rd-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px 16px; }
.rd-item { display: flex; flex-direction: column; gap: 2px; }
.rd-k { font-size: var(--text-xs, 12px); color: var(--ink-3, #999); }
.rd-v { font-size: var(--text-sm, 13px); color: var(--ink, #333); line-height: 20px; overflow-wrap: anywhere; }
.rd-tag { margin-left: 4px; }
.rd-timeline { padding-left: 4px; }
.rd-empty { font-size: var(--text-xs, 12px); color: var(--ink-3, #999); padding: 6px 0; }
.rd-coop { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; padding: 6px 8px; margin-bottom: 6px;
  background: var(--surface-2, #f7f8fa); border-radius: var(--r-2, 4px); font-size: var(--text-sm, 13px); }
.rd-coop-msg { flex: 1; min-width: 200px; overflow-wrap: anywhere; }
.rd-coop-reply { flex-basis: 100%; font-size: var(--text-xs, 12px); color: var(--ink-3, #999); }
.rd-danger-btn { color: var(--danger, #C0392B); }
.rd-form { display: flex; flex-direction: column; gap: 10px; }
.rd-form-row { display: flex; align-items: flex-start; gap: 8px; }
.rd-form-row > label { width: 72px; flex: none; font-size: var(--text-xs, 12px); color: var(--ink-2, #666);
  line-height: 32px; text-align: right; }
.rd-threeq { flex: 1; display: flex; flex-direction: column; gap: 6px; }
.rd-threeq-row { display: flex; gap: 8px; }
</style>
