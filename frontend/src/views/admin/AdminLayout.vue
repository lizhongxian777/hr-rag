<template>
  <el-container class="admin-layout">
    <!-- 桌面端侧边菜单 -->
    <el-aside width="222px" class="aside hide-on-mobile">
      <div class="logo" @click="router.push('/')">
        <span class="logo-mark">家</span>
        <span class="logo-text">家装知识库中台</span>
      </div>

      <el-menu :default-active="activeMenu" router class="menu">
        <el-menu-item index="/admin/dashboard">
          <el-icon><DataLine /></el-icon><span>运营看板</span>
        </el-menu-item>
        <el-menu-item index="/admin/documents">
          <el-icon><Files /></el-icon><span>知识库管理</span>
        </el-menu-item>
        <el-menu-item index="/admin/crawler">
          <el-icon><Connection /></el-icon><span>爬虫采集</span>
        </el-menu-item>
        <el-menu-item index="/admin/review">
          <el-icon><Stamp /></el-icon><span>采集审核</span>
          <el-badge v-if="pending" :value="pending" class="badge" />
        </el-menu-item>
        <el-menu-item index="/admin/hall">
          <el-icon><Promotion /></el-icon><span>大厅审核</span>
        </el-menu-item>
        <el-menu-item v-if="store.hasPerm('user:manage')" index="/admin/users">
          <el-icon><UserFilled /></el-icon><span>用户管理</span>
        </el-menu-item>
        <el-menu-item index="/admin/sessions">
          <el-icon><ChatLineSquare /></el-icon><span>会话记录</span>
        </el-menu-item>
        <!-- V2.8：商家子系统审核 -->
        <el-menu-item index="/admin/merchant-audit">
          <el-icon><Shop /></el-icon><span>商家入驻审核</span>
        </el-menu-item>
        <el-menu-item index="/admin/product-audit">
          <el-icon><Goods /></el-icon><span>商品审核</span>
        </el-menu-item>
        <el-menu-item index="/admin/changelog">
          <el-icon><Tickets /></el-icon><span>系统日志</span>
        </el-menu-item>
      </el-menu>

      <div class="aside-footer">仅用于毕业设计学习研究</div>
    </el-aside>

    <!-- 移动端：侧边菜单改为抽屉，从顶栏汉堡按钮打开 -->
    <el-drawer v-model="menuVisible" direction="ltr" size="76%" :with-header="false" class="admin-drawer">
      <div class="drawer-body">
        <div class="logo drawer-logo" @click="go('/')">
          <span class="logo-mark">家</span>
          <span class="logo-text">家装知识库中台</span>
        </div>
        <el-menu :default-active="activeMenu" router class="menu drawer-menu" @select="menuVisible = false">
          <el-menu-item index="/admin/dashboard">
            <el-icon><DataLine /></el-icon><span>运营看板</span>
          </el-menu-item>
          <el-menu-item index="/admin/documents">
            <el-icon><Files /></el-icon><span>知识库管理</span>
          </el-menu-item>
          <el-menu-item index="/admin/crawler">
            <el-icon><Connection /></el-icon><span>爬虫采集</span>
          </el-menu-item>
          <el-menu-item index="/admin/review">
            <el-icon><Stamp /></el-icon><span>采集审核</span>
            <el-badge v-if="pending" :value="pending" class="badge" />
          </el-menu-item>
          <el-menu-item index="/admin/hall">
            <el-icon><Promotion /></el-icon><span>大厅审核</span>
          </el-menu-item>
          <el-menu-item v-if="store.hasPerm('user:manage')" index="/admin/users">
            <el-icon><UserFilled /></el-icon><span>用户管理</span>
          </el-menu-item>
          <el-menu-item index="/admin/sessions">
            <el-icon><ChatLineSquare /></el-icon><span>会话记录</span>
          </el-menu-item>
          <!-- V2.8：商家子系统审核 -->
          <el-menu-item index="/admin/merchant-audit">
            <el-icon><Shop /></el-icon><span>商家入驻审核</span>
          </el-menu-item>
          <el-menu-item index="/admin/product-audit">
            <el-icon><Goods /></el-icon><span>商品审核</span>
          </el-menu-item>
          <el-menu-item index="/admin/changelog">
            <el-icon><Tickets /></el-icon><span>系统日志</span>
          </el-menu-item>
        </el-menu>
      </div>
    </el-drawer>

    <el-container>
      <el-header class="header">
        <div class="header-left">
          <el-button class="hamburger" text :icon="Menu" aria-label="打开菜单" @click="menuVisible = true" />
          <div class="crumb">{{ currentTitle }}</div>
        </div>
        <div class="header-right">
          <el-button text :icon="ChatDotRound" class="to-chat" @click="router.push('/')">问答首页</el-button>
          <!-- 统一账号菜单：个人中心 / 退出登录（后台也常驻右上角） -->
          <UserMenu />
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
import { ChatDotRound, ChatLineSquare, Connection, DataLine, Files, Goods, Menu, Promotion, Shop, Stamp, Tickets, UserFilled } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { pendingCount } from '@/api'
import UserMenu from '@/components/UserMenu.vue'

const route = useRoute()
const router = useRouter()
const store = useUserStore()
const pending = ref(0)
/** 移动端菜单抽屉 */
const menuVisible = ref(false)

const activeMenu = computed(() => route.path)
const currentTitle = computed(() => route.meta.title || '管理后台')

onMounted(async () => {
  if (!store.permissions.length) await store.loadPermissions()
  try {
    pending.value = await pendingCount()
  } catch (e) {
    pending.value = 0
  }
})

function go(path) {
  menuVisible.value = false
  router.push(path)
}
</script>

<style scoped>
.admin-layout {
  height: 100vh;
}

.aside {
  background: #1f2329;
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
  background: linear-gradient(135deg, #b9722f, #d89a5b);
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
  background: var(--brand);
  color: #fff;
}

.badge {
  margin-left: auto;
}

.badge :deep(.el-badge__content) {
  border: none;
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

.hamburger {
  display: none;
}

.crumb {
  font-size: 15px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.main {
  padding: 18px;
  background: var(--bg);
  overflow-y: auto;
}

/* 抽屉内 */
.drawer-body {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: #1f2329;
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

  .to-chat {
    display: none;
  }

  .main {
    padding: 10px;
  }
}
</style>
