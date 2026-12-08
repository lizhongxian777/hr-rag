<template>
  <div class="messages-page">
    <header class="topbar">
      <div class="brand" @click="router.push('/')">
        <div class="brand-logo">家</div>
        <div>
          <div class="brand-name">家装规范智能助手</div>
          <div class="brand-sub">业主端 · 与入驻商家一对一私聊</div>
        </div>
      </div>
      <nav class="nav">
        <button type="button" class="nav-item" @click="router.push('/')">智能问答</button>
        <button type="button" class="nav-item" @click="router.push('/mall')">装修好物</button>
        <button type="button" class="nav-item active">我的私信</button>
      </nav>
      <UserMenu />
    </header>

    <main class="body">
      <div class="page-head">
        <h1>我的私信</h1>
        <p>在商城的商品详情或商家卡片点击「联系商家」即可发起会话；同一商家只保留一个会话，消息实时双向同步</p>
      </div>
      <DirectChat :initial-conversation-id="initialId" empty-hint="暂无会话，去商城联系商家吧" />
    </main>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import UserMenu from '@/components/UserMenu.vue'
import DirectChat from '@/components/DirectChat.vue'

const route = useRoute()
const router = useRouter()
const initialId = computed(() => route.query.c ?? null)
</script>

<style scoped>
.messages-page { min-height: 100vh; background: var(--bg, #f7f6f4); }
.topbar {
  display: flex; align-items: center; justify-content: space-between; gap: 16px;
  padding: 12px 24px; background: #fff; border-bottom: 1px solid var(--line);
  position: sticky; top: 0; z-index: 10;
}
.brand { display: flex; align-items: center; gap: 10px; cursor: pointer; }
.brand-logo {
  width: 36px; height: 36px; border-radius: 10px; background: var(--brand); color: #fff;
  display: flex; align-items: center; justify-content: center; font-weight: 700; font-size: 17px;
}
.brand-name { font-size: 15px; font-weight: 700; color: var(--ink); }
.brand-sub { font-size: 11.5px; color: var(--ink-3); }
.nav { display: flex; gap: 4px; margin-left: 20px; flex: 1; }
.nav-item {
  border: none; background: transparent; padding: 7px 12px; border-radius: 8px;
  font-size: 13.5px; color: var(--ink-2); cursor: pointer;
}
.nav-item:hover { background: var(--brand-light); color: var(--brand-dark); }
.nav-item.active { background: var(--brand-light); color: var(--brand-dark); font-weight: 600; }
.body { max-width: 1080px; margin: 0 auto; padding: 22px 24px 48px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: var(--ink); }
.page-head p { margin: 0 0 18px; font-size: 13px; color: var(--ink-3); line-height: 1.7; }
@media (max-width: 760px) {
  .nav { display: none; }
  .body { padding: 14px 14px 40px; }
}
</style>
