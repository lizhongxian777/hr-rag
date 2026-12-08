<template>
  <div class="detail-page">
    <header class="topbar">
      <div class="brand" @click="router.push('/mall')">
        <div class="brand-logo">家</div>
        <div>
          <div class="brand-name">装修好物推荐</div>
          <div class="brand-sub">业主商城 · 站内商品详情</div>
        </div>
      </div>
      <nav class="nav">
        <button type="button" class="nav-item" @click="router.push('/')">智能问答</button>
        <button type="button" class="nav-item active" @click="router.push('/mall')">装修好物</button>
        <button type="button" class="nav-item" @click="router.push('/messages')">我的私信</button>
      </nav>
      <UserMenu />
    </header>

    <main v-loading="loading" class="body">
      <el-breadcrumb separator="/" class="crumb">
        <el-breadcrumb-item><a href="javascript:void(0)" @click="router.push('/mall')">装修好物</a></el-breadcrumb-item>
        <el-breadcrumb-item>站内商品详情</el-breadcrumb-item>
      </el-breadcrumb>

      <template v-if="detail">
        <el-alert v-if="detail.detailMode === 'INTERNAL'" type="info" show-icon :closable="false" class="mode-tip">
          <template #title>该商品未配置外部跳转 URL，以下内容为统一的站内详情终点；如需购买请联系商家</template>
        </el-alert>
        <el-alert v-else type="success" show-icon :closable="false" class="mode-tip">
          <template #title>该商品配置了商家指定的页面，可直接前往；本页同时保留完整站内资料</template>
        </el-alert>

        <section class="main-card">
          <div class="image-box">
            <img :src="resolveImage(detail, 'merchant')" :alt="detail.title"
                 @error="onImageError($event, detail.category)" />
          </div>
          <div class="info-box">
            <div class="badges">
              <el-tag size="small" effect="plain">{{ detail.category || '商品' }}</el-tag>
              <el-tag size="small" :type="auditLabel(detail.auditStatus).type" effect="plain">
                {{ auditLabel(detail.auditStatus).text }}
              </el-tag>
              <el-tag size="small" :type="detail.saleStatus === 'ON_SALE' ? 'success' : 'info'" effect="plain">
                {{ detail.saleStatus === 'ON_SALE' ? '已上架' : '未上架' }}
              </el-tag>
            </div>
            <h1>{{ detail.title }}</h1>
            <div class="price">{{ fmtPrice(detail.priceMin, detail.priceMax) }}</div>

            <el-descriptions :column="1" border size="small" class="base-info">
              <el-descriptions-item label="商品名称">{{ detail.title }}</el-descriptions-item>
              <el-descriptions-item label="所属商家">{{ detail.merchantName }}</el-descriptions-item>
              <el-descriptions-item label="品类">{{ detail.category || '—' }}</el-descriptions-item>
              <el-descriptions-item label="规格 / 基础信息">{{ detail.spec || '—' }}</el-descriptions-item>
              <el-descriptions-item label="参考价格">{{ fmtPrice(detail.priceMin, detail.priceMax) }}</el-descriptions-item>
              <el-descriptions-item label="跳转方式">
                {{ detail.detailMode === 'EXTERNAL' ? '商家指定外部页面' : '站内详情（未配置 URL）' }}
              </el-descriptions-item>
              <el-descriptions-item label="资料更新时间">{{ fmtTime(detail.updateTime) }}</el-descriptions-item>
            </el-descriptions>

            <div v-if="groupedTags(detail.tags).length" class="tags">
              <div v-for="g in groupedTags(detail.tags)" :key="g.label" class="tag-group">
                <span class="tag-type">{{ g.label }}</span>
                <el-tag v-for="(v, i) in g.values" :key="i" size="small" effect="plain">{{ v }}</el-tag>
              </div>
            </div>

            <div class="actions">
              <el-button type="primary" :icon="ChatDotRound" @click="contact">联系商家</el-button>
              <el-button v-if="detail.detailMode === 'EXTERNAL'" @click="openExternal">
                前往商家指定页面 ↗
              </el-button>
              <el-button text @click="router.push('/mall')">返回商城</el-button>
            </div>
          </div>
        </section>

        <section class="desc-card">
          <h2>商品详细介绍</h2>
          <p v-if="detail.description" class="desc-text">{{ detail.description }}</p>
          <el-empty v-else description="商家尚未填写详细介绍，可点击「联系商家」咨询" :image-size="70" />
          <p class="disclaimer-text">
            以上信息由入驻商家自行提供与维护，不属于国家标准条文，不构成国标符合性背书；
            选购与施工做法请结合设计要求及产品检测报告自行核对。
          </p>
        </section>

        <section class="merchant-card">
          <div class="mc-avatar">商</div>
          <div class="mc-info">
            <h3>{{ detail.merchantName }}</h3>
            <p>{{ detail.merchantIntro || '平台认证入驻商家' }}</p>
          </div>
          <el-button type="primary" plain :icon="ChatDotRound" @click="contact">发起一对一会话</el-button>
        </section>
      </template>

      <el-empty v-else-if="!loading" description="商品不存在或已下架" />
    </main>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ChatDotRound } from '@element-plus/icons-vue'
import UserMenu from '@/components/UserMenu.vue'
import { mallMerchantProductDetail, dmStart } from '@/api'
import {
  auditLabel, fmtPrice, groupedTags, onImageError, placeholderImage, resolveImage, safeUrl
} from '@/utils/product'

const route = useRoute()
const router = useRouter()
const detail = ref(null)
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    detail.value = await mallMerchantProductDetail(route.params.id)
  } catch (e) {
    detail.value = null
    ElMessage.error(e.message || '读取商品详情失败')
  } finally {
    loading.value = false
  }
}

function fmtTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 19)
}

function openExternal() {
  const url = safeUrl(detail.value?.detailUrl)
  if (url) window.open(url, '_blank', 'noopener,noreferrer')
  else ElMessage.warning('该商品未配置可用的外部链接')
}

/** 从详情页发起会话：带上当前商品作为咨询上下文，商家端会话里能看到商品名 */
async function contact() {
  if (!detail.value) return
  try {
    const conv = await dmStart({
      merchantId: detail.value.merchantId,
      productId: detail.value.id,
      content: `您好，我想咨询「${detail.value.title}」的价格与适用性。`
    })
    ElMessage.success('已发起会话')
    router.push({ path: '/messages', query: { c: conv.id } })
  } catch (e) {
    ElMessage.error(e.message || '发起会话失败')
  }
}

onMounted(load)
</script>

<style scoped>
.detail-page { min-height: 100vh; background: var(--bg, #f7f6f4); }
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

.body { max-width: 1000px; margin: 0 auto; padding: 20px 24px 48px; }
.crumb { margin-bottom: 16px; }
.mode-tip { margin-bottom: 16px; }

.main-card {
  display: grid; grid-template-columns: minmax(280px, 42%) 1fr; gap: 22px;
  background: #fff; border: 1px solid var(--line); border-radius: var(--radius); padding: 20px;
}
.image-box { border: 1px solid var(--line); border-radius: 10px; overflow: hidden; background: #f3f1ee; }
.image-box img { width: 100%; height: 100%; min-height: 280px; object-fit: cover; display: block; }
.badges { display: flex; gap: 6px; flex-wrap: wrap; }
.info-box h1 { margin: 12px 0 8px; font-size: 22px; line-height: 1.45; color: var(--ink); }
.price { font-size: 24px; font-weight: 700; color: #c2410c; margin-bottom: 14px; }
.base-info { margin-bottom: 12px; }
.tags { margin: 4px 0 12px; }
.tag-group { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.tag-type { font-size: 12px; color: var(--brand-dark); font-weight: 600; }
.actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 10px; }

.desc-card, .merchant-card {
  background: #fff; border: 1px solid var(--line); border-radius: var(--radius);
  padding: 18px 20px; margin-top: 16px;
}
.desc-card h2 { margin: 0 0 12px; font-size: 16px; color: var(--ink); }
.desc-text { margin: 0; font-size: 14px; line-height: 1.9; color: var(--ink-2); white-space: pre-wrap; }
.disclaimer-text {
  margin: 18px 0 0; padding-top: 12px; border-top: 1px dashed var(--line);
  font-size: 12px; line-height: 1.7; color: var(--ink-3);
}
.merchant-card { display: flex; align-items: center; gap: 14px; }
.mc-avatar {
  width: 46px; height: 46px; border-radius: 10px; background: #2f8f78; color: #fff;
  display: flex; align-items: center; justify-content: center; font-weight: 700; flex-shrink: 0;
}
.mc-info { flex: 1; min-width: 0; }
.mc-info h3 { margin: 0 0 4px; font-size: 15px; color: var(--ink); }
.mc-info p { margin: 0; font-size: 12.5px; color: var(--ink-3); line-height: 1.6; }

@media (max-width: 760px) {
  .main-card { grid-template-columns: 1fr; }
  .nav { display: none; }
  .body { padding: 14px 14px 40px; }
}
</style>
