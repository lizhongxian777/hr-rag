<template>
  <div class="merchant-messages">
    <div class="page-head">
      <div>
        <h2>业主咨询</h2>
        <p>与业主的一对一会话；只能看到并回复本店铺的会话，商品详情里的「联系商家」会直接创建会话</p>
      </div>
      <el-tag type="success" effect="plain" size="small">商家身份隔离</el-tag>
    </div>
    <DirectChat :initial-conversation-id="initialId" merchant-side
                empty-hint="还没有业主发起咨询，业主从商城联系后会显示在这里" />
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import DirectChat from '@/components/DirectChat.vue'

const route = useRoute()
const initialId = computed(() => route.query.c ?? null)
</script>

<style scoped>
.merchant-messages { max-width: 1080px; margin: 0 auto; }
.page-head {
  display: flex; align-items: flex-start; justify-content: space-between; gap: 12px;
  background: #fff; border: 1px solid var(--line); border-radius: var(--radius);
  padding: 14px 18px; margin-bottom: 14px;
}
.page-head h2 { margin: 0 0 4px; font-size: 17px; color: var(--ink); }
.page-head p { margin: 0; font-size: 12.5px; color: var(--ink-3); line-height: 1.6; }
</style>
