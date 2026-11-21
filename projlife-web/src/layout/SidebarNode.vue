<template>
  <!-- 菜单节点：有子级递归，叶子项以 permCode 为路由高亮键（UID-02 §二 导航树）；全菜单配图标 -->
  <el-submenu v-if="node.children && node.children.length" :index="node.permCode">
    <template slot="title">
      <i class="pl-menu-icon" :class="iconFor(node)" aria-hidden="true"></i>
      <span>{{ node.permName }}</span>
    </template>
    <sidebar-node v-for="child in node.children" :key="child.permCode" :node="child" />
  </el-submenu>
  <el-menu-item v-else :index="routeFor(node.permCode)">
    <i class="pl-menu-icon" :class="iconFor(node)" aria-hidden="true"></i>
    <span>{{ node.permName }}</span>
  </el-menu-item>
</template>

<script>
/** permCode → 路由映射（UID-05 §二 路由总表；后端菜单码 → 一级落位页） */
const ROUTE_BY_CODE = {
  'menu:ai': '/ai/chat',
  'menu:workbench': '/workbench',
  'menu:approval': '/workbench/todo',
  'menu:crm': '/crm/opportunity',
  'menu:contract': '/ct/contract',
  'menu:project': '/prj/project',
  'menu:bid': '/bid/notice',
  'menu:plm': '/plm/bom',
  'menu:plm:bom': '/plm/bom',
  'menu:plm:pcs': '/plm/pcs',
  'menu:scm': '/scm/po',
  'menu:inv': '/inv/txn',
  'menu:mes': '/mes/order',
  'menu:qms': '/qms/inspection',
  'menu:qms:inspection': '/qms/inspection',
  'menu:qms:8d': '/qms/8d',
  'menu:qms:spc': '/qms/spc',
  'menu:qms:gauges': '/qms/gauges',
  'menu:eam': '/eam/asset',
  'menu:eng': '/eng/dispatch',
  'menu:cost': '/cost/report',
  'menu:kb': '/kb/board/TOTAL',
  'menu:mdm': '/mdm/project',
  'menu:arc': '/arc/archive',
  'menu:agt': '/agt/app',
  'menu:notification': '/workbench/message',
  'menu:system': '/sys/user',
  'menu:system:user': '/sys/user',
  'menu:system:role': '/sys/role',
  'menu:system:dept': '/sys/dept',
  'menu:system:dict': '/sys/dict',
  'menu:system:config': '/sys/config',
  'menu:system:log': '/sys/log',
  'menu:system:monitor': '/sys/monitor',
  'menu:system:file': '/sys/file',
  'menu:system:agent': '/sys/agent-config'
}

/** permCode → 图标映射（Element UI 2.15 字体内置类，全菜单覆盖；折叠态 el-menu 自动仅显图标） */
const ICON_BY_CODE = {
  'menu:ai': 'el-icon-chat-dot-round',
  'menu:workbench': 'el-icon-s-home',
  'menu:notification': 'el-icon-bell',
  'menu:crm': 'el-icon-s-custom',
  'menu:contract': 'el-icon-s-order',
  'menu:project': 'el-icon-s-management',
  'menu:bid': 'el-icon-s-flag',
  'menu:plm': 'el-icon-s-open',
  'menu:scm': 'el-icon-s-shop',
  'menu:inv': 'el-icon-box',
  'menu:mes': 'el-icon-s-operation',
  'menu:qms': 'el-icon-s-check',
  'menu:eam': 'el-icon-s-tools',
  'menu:eng': 'el-icon-s-cooperation',
  'menu:cost': 'el-icon-s-finance',
  'menu:kb': 'el-icon-s-data',
  'menu:mdm': 'el-icon-s-grid',
  'menu:arc': 'el-icon-notebook-2',
  'menu:agt': 'el-icon-connection',
  'menu:system': 'el-icon-setting',
  'menu:system:user': 'el-icon-user',
  'menu:system:role': 'el-icon-key',
  'menu:system:dept': 'el-icon-office-building',
  'menu:system:dict': 'el-icon-collection',
  'menu:system:config': 'el-icon-set-up',
  'menu:system:log': 'el-icon-document',
  'menu:system:monitor': 'el-icon-monitor',
  'menu:system:agent': 'el-icon-cpu'
}

/** 未登记菜单码的兜底图标（与路由兜底同口径：开发态告警，不白屏） */
const FALLBACK_ICON = 'el-icon-menu'

export default {
  name: 'SidebarNode',
  props: {
    node: { type: Object, required: true }
  },
  methods: {
    routeFor(code) {
      // 未登记的菜单码回落工作台（开发环境 console.error，UID-04 §五 fail-closed）
      if (!ROUTE_BY_CODE[code]) {
        if (process.env.NODE_ENV !== 'production') {
          console.error('[sidebar] 未登记菜单码:', code)
        }
        return '/workbench'
      }
      return ROUTE_BY_CODE[code]
    },
    iconFor(node) {
      return ICON_BY_CODE[node.permCode] || FALLBACK_ICON
    }
  }
}
</script>

<style scoped>
/* 图标与 UID-02 侧栏令牌对齐：颜色继承菜单项（激活/悬停随主题），宽度固定保证折叠态对齐 */
.pl-menu-icon {
  width: 18px;
  margin-right: 8px;
  font-size: 16px;
  text-align: center;
  vertical-align: middle;
  color: inherit;
}
/* 折叠态（64px）：图标居中，隐藏文字由 el-menu 自身处理 */
.pl-menu-scroll >>> .el-menu--collapse .pl-menu-icon,
.el-menu--collapse .pl-menu-icon {
  margin-right: 0;
}
</style>
