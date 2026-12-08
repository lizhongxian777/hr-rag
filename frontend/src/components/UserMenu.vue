<template>
  <el-dropdown trigger="click" placement="bottom-end" @command="onCommand">
    <button class="user-trigger" type="button" :aria-label="`账号菜单：${store.displayName}`">
      <el-avatar :size="compact ? 28 : 32" class="avatar">{{ initial }}</el-avatar>
      <span v-if="!compact" class="meta">
        <span class="name">{{ store.displayName }}</span>
        <span class="role">{{ roleText }}</span>
      </span>
      <el-icon class="caret"><ArrowDown /></el-icon>
    </button>

    <template #dropdown>
      <div class="menu-head">
        <div class="menu-name">{{ store.displayName }}</div>
        <div class="menu-sub">{{ roleText }}<template v-if="store.user?.username"> · {{ store.user.username }}</template></div>
      </div>
      <el-dropdown-menu>
        <el-dropdown-item command="chat" :icon="ChatDotRound">智能问答</el-dropdown-item>
        <el-dropdown-item command="hall" :icon="Coordinate">问答大厅</el-dropdown-item>
        <el-dropdown-item command="favorite" :icon="Star">我的收藏</el-dropdown-item>
        <el-dropdown-item command="house" :icon="OfficeBuilding">我的房屋</el-dropdown-item>
        <el-dropdown-item command="skills" :icon="MagicStick">技能广场</el-dropdown-item>
        <el-dropdown-item command="mall" :icon="ShoppingBag">商城推荐</el-dropdown-item>
        <el-dropdown-item command="messages" :icon="Message">我的私信</el-dropdown-item>
        <el-dropdown-item command="profile" :icon="User">个人中心</el-dropdown-item>
        <el-dropdown-item v-if="store.isAdmin" command="admin" :icon="Setting">管理后台</el-dropdown-item>
        <el-dropdown-item command="logout" :icon="SwitchButton" divided class="logout-item">
          退出登录
        </el-dropdown-item>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowDown, ChatDotRound, Coordinate, MagicStick, Message, OfficeBuilding, Setting, ShoppingBag, Star, SwitchButton, User } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { useLogout } from '@/composables/useLogout'

/**
 * 统一账号菜单。
 * 业主端与管理端共用同一个组件，保证"个人中心 / 管理后台 / 退出登录"三处入口行为一致。
 * 窄屏（≤820px）只显示头像，但点击后菜单项文字完整，退出入口依然清晰可辨。
 */
const router = useRouter()
const store = useUserStore()
const { logout } = useLogout()

const compact = ref(typeof window !== 'undefined' ? window.innerWidth <= 820 : false)

function syncCompact() {
  compact.value = window.innerWidth <= 820
}

onMounted(() => window.addEventListener('resize', syncCompact))
onBeforeUnmount(() => window.removeEventListener('resize', syncCompact))

const initial = computed(() => (store.displayName || '未').slice(0, 1))
const roleText = computed(() => (store.user?.roleNames?.join(' / ')) || '业主用户')

function onCommand(command) {
  if (command === 'chat') {
    router.push('/')
  } else if (command === 'hall') {
    router.push('/hall')
  } else if (command === 'favorite') {
    router.push('/favorites')
  } else if (command === 'house') {
    router.push('/house')
  } else if (command === 'skills') {
    router.push('/skills')
  } else if (command === 'mall') {
    router.push('/mall')
  } else if (command === 'messages') {
    router.push('/messages')
  } else if (command === 'profile') {
    router.push('/profile')
  } else if (command === 'admin') {
    router.push('/admin/dashboard')
  } else if (command === 'logout') {
    logout()
  }
}
</script>

<style scoped>
.user-trigger {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px 4px 4px;
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 22px;
  cursor: pointer;
  transition: all 0.15s;
}

.user-trigger:hover {
  border-color: var(--brand);
  box-shadow: var(--shadow);
}

.avatar {
  background: var(--brand);
  color: #fff;
  font-size: 12.5px;
}

.meta {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  line-height: 1.15;
  max-width: 150px;
}

.name {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-1);
  max-width: 150px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.role {
  font-size: 10.5px;
  color: var(--ink-3);
  max-width: 150px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.caret {
  color: var(--ink-3);
  font-size: 12px;
}

.menu-head {
  padding: 10px 16px 8px;
  border-bottom: 1px solid var(--line);
  min-width: 168px;
}

.menu-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-1);
}

.menu-sub {
  font-size: 11.5px;
  color: var(--ink-3);
  margin-top: 2px;
}

.logout-item {
  color: #d9534f;
}

.logout-item:hover {
  color: #d9534f;
  background: #fdf2f2;
}
</style>
