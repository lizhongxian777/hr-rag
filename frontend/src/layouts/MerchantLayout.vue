<template>
  <el-container class="merchant-layout">
    <!-- 桌面端侧边菜单 -->
    <el-aside width="222px" class="aside hide-on-mobile">
      <div class="logo" @click="router.push('/merchant')">
        <span class="logo-mark">商</span>
        <span class="logo-text">家装国标助手</span>
      </div>

      <el-menu :default-active="activeMenu" router class="menu">
        <el-menu-item index="/merchant">
          <el-icon><DataLine /></el-icon><span>工作台概览</span>
        </el-menu-item>
        <el-menu-item index="/merchant/products">
          <el-icon><Goods /></el-icon><span>商品管理</span>
        </el-menu-item>
        <el-menu-item index="/merchant/messages">
          <el-icon><ChatDotRound /></el-icon><span>业主咨询</span>
        </el-menu-item>
        <el-menu-item index="/merchant/dashboard">
          <el-icon><TrendCharts /></el-icon><span>需求趋势看板</span>
        </el-menu-item>
      </el-menu>

      <div class="aside-footer">商家工作台 · 独立于业主端</div>
    </el-aside>

    <!-- 移动端：侧边菜单改为抽屉 -->
    <el-drawer v-model="menuVisible" direction="ltr" size="76%" :with-header="false" class="merchant-drawer">
      <div class="drawer-body">
        <div class="logo drawer-logo" @click="go('/merchant')">
          <span class="logo-mark">商</span>
          <span class="logo-text">家装国标助手</span>
        </div>
        <el-menu :default-active="activeMenu" router class="menu drawer-menu" @select="menuVisible = false">
          <el-menu-item index="/merchant">
            <el-icon><DataLine /></el-icon><span>工作台概览</span>
          </el-menu-item>
          <el-menu-item index="/merchant/products">
            <el-icon><Goods /></el-icon><span>商品管理</span>
          </el-menu-item>
          <el-menu-item index="/merchant/messages">
            <el-icon><ChatDotRound /></el-icon><span>业主咨询</span>
          </el-menu-item>
          <el-menu-item index="/merchant/dashboard">
            <el-icon><TrendCharts /></el-icon><span>需求趋势看板</span>
          </el-menu-item>
        </el-menu>
      </div>
    </el-drawer>

    <el-container>
      <el-header class="header">
        <div class="header-left">
          <el-button class="hamburger" text :icon="Menu" aria-label="打开菜单" @click="menuVisible = true" />
          <div class="brand">家装国标助手 · 商家工作台</div>
          <div class="crumb">/ {{ currentTitle }}</div>
        </div>
        <div class="header-right">
          <el-tag type="success" effect="plain" size="small" class="merchant-name">{{ merchantName }}</el-tag>
          <el-button text :icon="SwitchButton" @click="doLogout">退出登录</el-button>
        </div>
      </el-header>

      <el-main class="main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ChatDotRound, DataLine, Goods, Menu, SwitchButton, TrendCharts } from '@element-plus/icons-vue'
import { merchantMe } from '@/api'
import { useUserStore } from '@/stores/user'
import { useLogout } from '@/composables/useLogout'

/**
 * V2.8 商家工作台布局：结构沿用 AdminLayout，但主色改为蓝青色以明确区分业主端 / 管理端。
 * 商家名称从 /merchant/me 获取；退出登录复用统一 useLogout 组合式函数。
 */
const route = useRoute()
const router = useRouter()
const store = useUserStore()
const { logout } = useLogout()

const menuVisible = ref(false)
const merchantName = ref('商家账号')
const activeMenu = computed(() => route.path)
const currentTitle = computed(() => route.meta.title || '工作台概览')

onMounted(async () => {
  try {
    const me = await merchantMe()
    merchantName.value = me?.name || store.displayName
  } catch (e) {
    merchantName.value = store.displayName
  }
})

function go(path) {
  menuVisible.value = false
  router.push(path)
}

function doLogout() {
  menuVisible.value = false
  logout()
}
</script>

<style scoped>
.merchant-layout {
  --m-brand: #1f6f8b;
  height: 100vh;
}

.aside {
  background: #17232b;
  color: #fff;
  display: flex;
  flex-direction: column;
  padding-top: 14px;
}

.logo {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 18px 18px;
  cursor: pointer;
}

.logo-mark {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: linear-gradient(135deg, #1f6f8b, #4aa3bf);
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
}

.logo-text {
  font-size: 13.5px;
  font-weight: 600;
  letter-spacing: 0.5px;
}

.menu {
  flex: 1;
  background: transparent;
  border-right: none;
}

.menu :deep(.el-menu-item) {
  color: #c9cdd4;
  height: 46px;
  margin: 2px 10px;
  border-radius: 8px;
}

.menu :deep(.el-menu-item:hover) {
  background: rgba(255, 255, 255, 0.08);
  color: #fff;
}

.menu :deep(.el-menu-item.is-active) {
  background: var(--m-brand);
  color: #fff;
}

.aside-footer {
  padding: 14px 18px;
  font-size: 11px;
  color: #6b7280;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}

.header {
  height: 60px;
  background: #fff;
  border-bottom: 1px solid var(--line);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 16px;
}

.header-left,
.header-right {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.brand {
  font-size: 15px;
  font-weight: 700;
  color: var(--m-brand);
  white-space: nowrap;
}

.crumb {
  font-size: 13px;
  color: var(--ink-3);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.merchant-name {
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hamburger {
  display: none;
}

.main {
  padding: 18px;
  background: var(--bg);
  overflow-y: auto;
}

.drawer-body {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: #17232b;
  color: #fff;
  padding-top: 14px;
}

.drawer-logo {
  padding-bottom: 10px;
}

.drawer-menu {
  flex: 1;
}

@media (max-width: 900px) {
  .hide-on-mobile {
    display: none;
  }

  .hamburger {
    display: inline-flex;
  }

  .header {
    height: 54px;
    padding: 0 8px;
  }

  .crumb {
    display: none;
  }

  .brand {
    font-size: 13px;
  }

  .main {
    padding: 10px;
  }
}
</style>
