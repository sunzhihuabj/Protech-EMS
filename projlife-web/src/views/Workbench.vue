<template>
  <div class="pl-page wb">
    <!-- R34 工作台重构（UI 开发包 03 规格）：数据源切 /workbench/summary 聚合接口（单源）；
         五区 = 问候区 / 指标卡×4（PtMetric 下钻）/ 双列（待我处理·红灯）/ 通知 / 快捷入口 + 命令面板。
         R43 控制台重设计：自带头部（路由 meta.headless）；待我处理提到左主列，红灯事项右列；
         快捷入口由整行大磁贴改为右列紧凑图标格。数据、下钻、权限控制均不变。 -->
    <div class="pl-page-head">
      <div class="pl-page-head-main">
        <h1 class="pl-page-title">{{ summary.greeting || greeting }}，{{ me.realName || me.username }}</h1>
        <p class="pl-page-desc wb-sub">
          <el-tag size="mini" effect="plain" class="wb-scope-tag">{{ dataScopeLabel }}数据</el-tag>
          <span>今天是 {{ summary.today || todayText }} · {{ heroBrief }}</span>
        </p>
      </div>
      <div class="pl-page-head-actions">
        <el-button @click="loadSummary"><pt-icon name="refresh-cw" :size="14" />刷新快照</el-button>
        <el-button type="primary" @click="cmdPanel = true"><pt-icon name="plus" :size="14" />快捷新建</el-button>
      </div>
    </div>

    <!-- 指标卡区：PtMetric ×4（signing/projects/overdue/approve），value=null 隐藏（快照缺失不造假） -->
    <div class="wb-metrics" v-loading="loading">
      <pt-metric v-for="m in metricCards" :key="m.key"
                 :label="m.label" :actual="Number(m.value)" :target="m.target == null ? null : Number(m.target)"
                 :trend="m.trend || 0" :precision="0" :spark="m.spark || null"
                 @click.native="drill(m.key)" />
      <div v-if="metricCards.length === 0 && !loading" class="wb-stat wb-stat--empty">
        <div class="wb-stat-label">经营快照</div>
        <div class="wb-stat-empty-text">指标定义后此处自动显示</div>
      </div>
    </div>

    <div class="wb-grid">
      <!-- 左主列：待我处理 / 最新通知 -->
      <el-card shadow="never" class="wb-card">
        <div slot="header" class="wb-card-head">
          <span class="wb-card-title">待我处理</span>
          <span class="wb-card-sub">按滞留时长降序</span>
          <el-button class="wb-card-op" type="text" @click="$router.push('/workbench/todo')">待办中心<pt-icon name="arrow-right" :size="14" /></el-button>
        </div>
        <div v-if="(summary.todos || []).length === 0 && !loading" class="wb-empty"><pt-icon name="circle-check" :size="16" />暂无待我处理事项</div>
        <div v-for="t in summary.todos || []" :key="t.id" class="wb-row">
          <el-tag size="mini" type="info">{{ t.type }}</el-tag>
          <span class="wb-row-title" :title="t.title">{{ t.title }}</span>
          <span class="wb-row-meta">{{ t.submitter }} · 滞留 {{ t.waitingHours }}h</span>
          <el-button type="text" @click="$router.push(t.bizUrl || '/workbench/todo')">去处理</el-button>
        </div>
        <template v-if="loading"><div v-for="i in 3" :key="'ts' + i" class="wb-notif-skel"></div></template>
      </el-card>

      <el-card shadow="never" class="wb-card">
        <div slot="header" class="wb-card-head">
          <span class="wb-card-title">最新通知</span>
          <el-button class="wb-card-op" type="text" @click="$router.push('/workbench/message')">全部<pt-icon name="arrow-right" :size="14" /></el-button>
        </div>
        <div v-if="notifications.length === 0 && !notifLoading" class="wb-empty"><pt-icon name="bell" :size="16" />暂无通知，有新消息时会在这里提醒你</div>
        <div v-for="n in notifications" :key="n.id" class="wb-row" :class="{ 'is-unread': n.isRead === 0 }">
          <span class="wb-read-dot" aria-hidden="true"></span>
          <span class="wb-row-title" :title="n.title">{{ n.title }}</span>
          <span class="wb-row-meta">{{ shortTime(n.createdAt) }}</span>
        </div>
        <template v-if="notifLoading">
          <div v-for="i in 3" :key="'sk' + i" class="wb-notif-skel"></div>
        </template>
      </el-card>

      <!-- 右列：红灯事项 / 快捷入口 -->
      <el-card shadow="never" class="wb-card">
        <div slot="header" class="wb-card-head">
          <span class="wb-card-title">红灯事项</span>
          <span class="wb-card-sub">BLOCKED · 需责任人跟催</span>
          <el-button class="wb-card-op" type="text" @click="$router.push('/kb/board/TOTAL')">查看九板<pt-icon name="arrow-right" :size="14" /></el-button>
        </div>
        <div v-if="(summary.redLights || []).length === 0 && !loading" class="wb-empty"><pt-icon name="circle-check" :size="16" />无红灯事项，绿灯运行</div>
        <div v-for="r in summary.redLights || []" :key="r.bizType + '-' + r.bizId" class="wb-row">
          <el-tag size="mini" :type="r.level === 'RED' ? 'danger' : 'warning'">{{ r.level === 'RED' ? '红灯' : '黄灯' }}</el-tag>
          <span class="wb-row-title" :title="r.title">{{ r.title }}</span>
          <span class="wb-row-meta">{{ r.owner }}</span>
          <el-button type="text" @click="$router.push(redLightTarget(r))">处理</el-button>
        </div>
        <template v-if="loading"><div v-for="i in 3" :key="'rs' + i" class="wb-notif-skel"></div></template>
      </el-card>

      <!-- 快捷入口（8 入口；v-permission 控显隐——有新建权限才显示对应入口） -->
      <el-card shadow="never" class="wb-card wb-card--quick">
        <div slot="header" class="wb-card-head"><span class="wb-card-title">快捷入口</span></div>
        <div class="wb-quick">
          <button v-for="q in quickLinks" :key="q.path" class="wb-quick-item" v-permission="q.perm"
                  @click="$router.push(q.path)">
            <span class="wb-quick-ico"><pt-icon :name="q.icon" :size="18" /></span>
            <span>{{ q.label }}</span>
          </button>
        </div>
      </el-card>
    </div>

    <!-- 命令面板（快捷新建：聚合快捷入口） -->
    <el-dialog title="快捷新建" :visible.sync="cmdPanel" width="420px">
      <div class="wb-quick">
        <button v-for="q in quickLinks" :key="'c' + q.path" class="wb-quick-item" v-permission="q.perm"
                @click="$router.push(q.path); cmdPanel = false">
          <span class="wb-quick-ico"><pt-icon :name="q.icon" :size="18" /></span>
          <span>{{ q.label }}</span>
        </button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import http from '@/api/request'
import { fmtShort } from '@/utils/format'
import { showError } from '@/api/request'
import { PtMetric } from '@/components/pt'

const SCOPE_LABELS = { SELF: '本人', DEPT: '本部门', DEPT_SUB: '本部门及下级', PROJECT: '项目成员', ALL: '全局' }

/** 指标卡下钻映射（03 规格 §2：签约额→合同、在制→项目、逾期→合同、待审批→待办中心） */
const METRIC_DRILL = {
  signing: '/ct/contract',
  projects: '/prj/project',
  overdue: '/ct/contract',
  approve: '/workbench/todo'
}

export default {
  name: 'Workbench',
  components: { PtMetric },
  data() {
    return {
      summary: {},
      loading: false,
      cmdPanel: false,
      notifications: [], notifLoading: false
    }
  },
  computed: {
    me() {
      return this.$store.state.user || {}
    },
    dataScopeLabel() {
      return SCOPE_LABELS[(this.$store.state.user || {}).dataScope] || '本人'
    },
    greeting() {
      const h = new Date().getHours()
      if (h < 6) return '夜深了'
      if (h < 12) return '早上好'
      if (h < 14) return '中午好'
      if (h < 18) return '下午好'
      return '晚上好'
    },
    todayText() {
      const d = new Date()
      const week = ['日', '一', '二', '三', '四', '五', '六'][d.getDay()]
      return `${d.getFullYear()} 年 ${d.getMonth() + 1} 月 ${d.getDate()} 日 · 周${week}`
    },
    /** 概要句：待办数/红灯数与列表卡同源渲染（03 规格 §6.1 不二次请求） */
    heroBrief() {
      const reds = (this.summary.redLights || []).length
      const todos = (this.summary.todos || []).length
      return `红灯事项 ${reds} · 待我处理 ${todos}`
    },
    /** 03 规格 4 项指标（value=null 隐藏——快照缺失不造假数） */
    metricCards() {
      return (this.summary.metrics || []).filter(m => m.value !== null && m.value !== undefined)
    },
    quickLinks() {
      return [
        { path: '/crm/opportunity', label: '商机', icon: 'target', perm: 'crm:opportunity:create' },
        { path: '/ct/contract', label: '合同', icon: 'file-signature', perm: 'contract:create' },
        { path: '/bid/notice', label: '标讯', icon: 'megaphone' },
        { path: '/inv/txn', label: '库存', icon: 'box' },
        { path: '/aps/schedule', label: '生产排程', icon: 'calendar' },
        { path: '/qms/inspection', label: '质检录入', icon: 'clipboard-check' },
        { path: '/eng/dispatch', label: '派工单', icon: 'users' },
        { path: '/kb/board/TOTAL', label: '经营看板', icon: 'layout-dashboard' }
      ]
    }
  },
  mounted() {
    this.loadSummary()
    this.loadNotifications()
  },
  methods: {
    /** 单源聚合（03 规格 §5）：分区兜底——summary 不可用时通知独立重试 */
    loadSummary() {
      this.loading = true
      http.get('/workbench/summary').then(body => {
        this.summary = body.data || {}
      }).catch(showError).finally(() => { this.loading = false })
    },
    loadNotifications() {
      this.notifLoading = true
      http.get('/notifications', { params: { pageNum: 1, pageSize: 5 } }).then(body => {
        this.notifications = (body.data && body.data.records) || []
      }).catch(() => {}).finally(() => { this.notifLoading = false })
    },
    drill(key) {
      const path = METRIC_DRILL[key]
      if (path) this.$router.push(path)
    },
    /** 红灯下钻（03 规格 §2：KB_CARD 类跳九板，其余类型随批次扩展映射） */
    redLightTarget(r) {
      return '/kb/board/TOTAL'
    },
    shortTime(ts) {
      return fmtShort(ts)
    }
  }
}
</script>

<style scoped>
@import './Workbench.css';
</style>

<style scoped>
/* R34：动效可达性豁免（验收 16 断言锚点）——骨架 shimmer 与页面动画在 reduce 下停用 */
@media (prefers-reduced-motion: reduce) {
  .wb-notif-skel { animation: none; }
  .pl-page > * { animation: none; }
}
</style>
