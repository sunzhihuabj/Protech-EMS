<template>
  <!-- 菜单节点：有子级递归，叶子项以 permCode 为路由高亮键（UID-02 §二 导航树）；全菜单配图标。
       映射表（permCode → 路由 / 图标）在 menuMap.js，与顶栏面包屑共用一份。 -->
  <el-submenu v-if="node.children && node.children.length" :index="node.permCode">
    <template slot="title">
      <pt-icon :name="iconFor(node.permCode)" :size="16" class="pl-menu-icon" />
      <span>{{ node.permName }}</span>
    </template>
    <sidebar-node v-for="child in node.children" :key="child.permCode" :node="child" />
  </el-submenu>
  <el-menu-item v-else :index="routeFor(node.permCode)">
    <pt-icon :name="iconFor(node.permCode)" :size="16" class="pl-menu-icon" />
    <span>{{ node.permName }}</span>
  </el-menu-item>
</template>

<script>
import { routeFor, iconFor } from './menuMap'

export default {
  name: 'SidebarNode',
  props: {
    node: { type: Object, required: true }
  },
  methods: {
    routeFor,
    iconFor
  }
}
</script>

<style scoped>
/* 图标：默认侧栏三级墨色，悬停/激活跟随菜单项文字色；宽度固定，保证折叠态图标居中。
   颜色写在图标上而不是继承：Element 的行内 color 只作用于菜单项文字。 */
.pl-menu-icon {
  margin-right: 10px; color: var(--sidebar-ink-3); vertical-align: middle;
  transition: color var(--dur-fast, 100ms) var(--ease-out, ease);
}
.is-active ::v-deep .pl-menu-icon { color: var(--accent); }
/* 折叠态（64px）：图标居中，文字由 el-menu 自身隐藏；Element 给包裹层写死了行内 padding */
.pl-menu-scroll ::v-deep .el-menu--collapse .pl-menu-icon,
.el-menu--collapse .pl-menu-icon { margin-right: 0; }
</style>
