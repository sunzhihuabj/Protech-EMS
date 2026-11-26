<template>
  <div class="pl-page wb">
    <!-- R34 工作台重构（UI 开发包 03 规格）：数据源切 /workbench/summary 聚合接口（单源）；
         五区 = 问候区 / 指标卡×4（PtMetric 下钻）/ 双列（红灯·待我处理）/ 通知 / 快捷磁贴 + 命令面板 -->
    <!-- 1 问候区 -->
    <div class="wb-hero">
      <div>
        <h2 class="wb-hello">{{ summary.greeting || greeting }}，{{ me.realName || me.username }}</h2>
        <p class="wb-sub">
          <el-tag size="mini" class="wb-scope-tag" effect="plain">{{ dataScopeLabel }}数据</el-tag>
          <span>今天是 {{ summary.today || todayText }}，{{ heroBrief }}</span>
        </p>
      </div>
      <div class="wb-hero-actions">
        <el-button size="small" type="primary" icon="el-icon-plus" plain @click="cmdPanel = true">快捷新建</el-button>
        <el-button size="small" icon="el-icon-refresh" plain @click="loadSummary">刷新快照</el-button>
      </div>
    </div>

    <!-- 2 指标卡区：PtMetric ×4（signing/projects/overdue/approve），value=null 隐藏（快照缺失不造假） -->
    <div class="wb-metrics" v-loading="loading">
      <pt-metric v-for="m in metricCards" :key="m.key"
                 :label="m.label" :actual="Number(m.value)" :target="m.target == null ? null : Number(m.target)"
                 :trend="m.trend || 0" :precision="0" :spark="m.spark || null"
                 class="wb-metric-card" @click.native="drill(m.key)" />
      <div v-if="metricCards.length === 0 && !loading" class="wb-stat wb-stat--empty">
        <div class="wb-stat-label">经营快照</div>
        <div class="wb-stat-empty-text">指标定义后此处自动显示</div>
      </div>
    </div>

    <!-- 3 双列区：左红灯事项 / 右待我处理 + 通知 -->
    <el-row :gutter="16" class="wb-row">
      <el-col :span="10">
        <el-card shadow="never" class="wb-card">
          <div slot="header" class="wb-card-head">
            <span class="wb-card-title">红灯事项</span>
            <span class="wb-card-sub">BLOCKED · 需责任人跟催</span>
            <el-button class="wb-card-op" type="text" size="mini" @click="$router.push('/kb/board/TOTAL')">查看九板</el-button>
          </div>
          <el-empty v-if="(summary.redLights || []).length === 0 && !loading" description="无红灯事项，绿灯运行" :image-size="50" />
          <div v-for="r in summary.redLights || []" :key="r.bizType + '-' + r.bizId" class="wb-notif">
            <el-tag size="mini" :type="r.level === 'RED' ? 'danger' : 'warning'">{{ r.level === 'RED' ? '红灯' : '黄灯' }}</el-tag>
            <span class="wb-notif-title">{{ r.title }}</span>
            <span class="wb-notif-time">{{ r.owner }}</span>
            <el-button type="text" size="mini" @click="$router.push(redLightTarget(r))">处理</el-button>
          </div>
          <template v-if="loading"><div v-for="i in 3" :key="'rs' + i" class="wb-notif-skel"></div></template>
        </el-card>
      </el-col>
      <el-col :span="14">
        <el-card shadow="never" class="wb-card">
          <div slot="header" class="wb-card-head">
            <span class="wb-card-title">待我处理</span>
            <span class="wb-card-sub">按滞留时长降序</span>
            <el-button class="wb-card-op" type="text" size="mini" @click="$router.push('/workbench/todo')">待办中心</el-button>
          </div>
          <el-empty v-if="(summary.todos || []).length === 0 && !loading" description="暂无待我处理事项" :image-size="50" />
          <div v-for="t in summary.todos || []" :key="t.id" class="wb-notif">
            <el-tag size="mini" type="info">{{ t.type }}</el-tag>
            <span class="wb-notif-title">{{ t.title }}</span>
            <span class="wb-notif-time">{{ t.submitter }} · 滞留 {{ t.waitingHours }}h</span>
            <el-button type="text" size="mini" @click="$router.push(t.bizUrl || '/workbench/todo')">去处理</el-button>
          </div>
          <template v-if="loading"><div v-for="i in 3" :key="'ts' + i" class="wb-notif-skel"></div></template>
        </el-card>

        <el-card shadow="never" class="wb-card" style="margin-top: 16px">
          <div slot="header" class="wb-card-head">
            <span class="wb-card-title">最新通知</span>
            <el-button class="wb-card-op" type="text" size="mini" @click="$router.push('/workbench/message')">全部</el-button>
          </div>
          <pt-empty v-if="notifications.length === 0 && !notifLoading" type="no-result" title="暂无通知" hint="有新消息时会在这里提醒你" />
          <div v-for="n in notifications" :key="n.id" class="wb-notif" :class="{ 'is-unread': n.isRead === 0 }">
            <i class="el-icon-chat-dot-square wb-notif-ico"></i>
            <span class="wb-notif-title">{{ n.title }}</span>
            <span class="wb-notif-time">{{ shortTime(n.createdAt) }}</span>
          </div>
          <template v-if="notifLoading">
            <div v-for="i in 3" :key="'sk'+i" class="wb-notif-skel"></div>
          </template>
        </el-card>
      </el-col>
    </el-row>

    <!-- 4 快捷磁贴区（8 入口；v-permission 控显隐——有新建权限才显示对应磁贴） -->
    <el-card shadow="never" class="wb-card" style="margin-top: 16px">
      <div slot="header" class="wb-card-head"><span class="wb-card-title">快捷入口</span></div>
      <div class="wb-quick">
        <button v-for="q in quickLinks" :key="q.path" class="wb-quick-item" v-permission="q.perm"
                @click="$router.push(q.path)">
          <i :class="q.icon"></i>
          <span>{{ q.label }}</span>
        </button>
      </div>
    </el-card>

    <!-- 5 命令面板（+快捷新建：聚合磁贴入口） -->
    <el-dialog title="快捷新建" :visible.sync="cmdPanel" width="420px">
      <div class="wb-quick">
        <button v-for="q in quickLinks" :key="'c' + q.path" class="wb-quick-item" v-permission="q.perm"
                @click="$router.push(q.path); cmdPanel = false">
          <i :class="q.icon"></i>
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
import { PtEmpty } from '@/components/pt'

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
  components: { PtEmpty },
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
      return `今日经营快照已就绪 · 红灯事项 ${reds} · 待我处理 ${todos}`
    },
    /** 03 规格 4 项指标（value=null 隐藏——快照缺失不造假数） */
    metricCards() {
      return (this.summary.metrics || []).filter(m => m.value !== null && m.value !== undefined)
    },
    quickLinks() {
      return [
        { path: '/crm/opportunity', label: '商机', icon: 'el-icon-s-data', perm: 'crm:opportunity:create' },
        { path: '/ct/contract', label: '合同', icon: 'el-icon-s-order', perm: 'contract:create' },
        { path: '/bid/notice', label: '标讯', icon: 'el-icon-megaphone' },
        { path: '/inv/txn', label: '库存', icon: 'el-icon-box' },
        { path: '/aps/schedule', label: '生产排程', icon: 'el-icon-set-up' },
        { path: '/qms/inspection', label: '质检录入', icon: 'el-icon-finished' },
        { path: '/eng/dispatch', label: '派工单', icon: 'el-icon-s-custom' },
        { path: '/kb/board/TOTAL', label: '经营看板', icon: 'el-icon-data-board' }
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
