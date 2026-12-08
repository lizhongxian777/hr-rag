<template>
  <div class="page-card">
    <div class="toolbar">
      <el-input v-model="query.keyword" placeholder="搜索账号 / 姓名 / 手机号" clearable style="width: 220px"
                :prefix-icon="Search" @keyup.enter="load" @clear="load" />
      <el-select v-model="query.roleCode" placeholder="全部角色" clearable style="width: 150px" @change="load">
        <el-option v-for="r in roles" :key="r.roleCode" :label="r.roleName" :value="r.roleCode" />
      </el-select>
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 120px" @change="load">
        <el-option label="启用" :value="1" />
        <el-option label="禁用" :value="0" />
      </el-select>
      <el-button type="primary" :icon="Plus" @click="openCreate">新增用户</el-button>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="username" label="账号" width="140" />
      <el-table-column prop="realName" label="姓名" width="120" />
      <el-table-column label="角色" min-width="170">
        <template #default="{ row }">
          <el-tag v-for="(r, i) in row.roleNames" :key="i" size="small" class="role-tag"
                  :type="r.includes('超级') ? 'danger' : r.includes('知识库') ? 'warning' : 'info'">
            {{ r }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="phone" label="手机号" width="130" />
      <el-table-column prop="email" label="邮箱" min-width="160" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-switch v-model="row.status" :active-value="1" :inactive-value="0"
                     @change="(v) => changeStatus(row, v)" />
        </template>
      </el-table-column>
      <el-table-column prop="lastLoginTime" label="最近登录" width="170" />
      <el-table-column label="操作" width="210" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button size="small" link @click="resetPwd(row)">重置密码</el-button>
          <el-button size="small" link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination class="pager" background layout="total, prev, pager, next" :total="total"
                   v-model:current-page="query.current" v-model:page-size="query.size" @change="load" />

    <!-- 新增 -->
    <el-dialog v-model="createVisible" title="新增用户" width="480px">
      <el-form ref="createRef" :model="createForm" :rules="createRules" label-width="80px">
        <el-form-item label="账号" prop="username">
          <el-input v-model="createForm.username" placeholder="3-50 位字母数字" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input v-model="createForm.password" type="password" show-password placeholder="至少 6 位" />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="createForm.realName" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="createForm.phone" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="createForm.email" />
        </el-form-item>
        <el-form-item label="角色" prop="roleCode">
          <el-select v-model="createForm.roleCode" style="width: 100%">
            <el-option v-for="r in roles" :key="r.roleCode" :label="r.roleName" :value="r.roleCode" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- 编辑 -->
    <el-dialog v-model="editVisible" title="编辑用户" width="480px">
      <el-form :model="editForm" label-width="80px">
        <el-form-item label="账号">
          <el-input :model-value="current?.username" disabled />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="editForm.realName" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="editForm.phone" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="editForm.email" />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="editForm.roleCodes" multiple style="width: 100%">
            <el-option v-for="r in roles" :key="r.roleCode" :label="r.roleName" :value="r.roleCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="editForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  assignRoles, createUser, deleteUser, listRoles, pageUsers, resetPassword, updateUser, updateUserStatus
} from '@/api'

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const roles = ref([])
const query = reactive({ current: 1, size: 10, keyword: '', roleCode: '', status: undefined })

const createVisible = ref(false)
const editVisible = ref(false)
const createRef = ref()
const current = ref(null)

const createForm = reactive({ username: '', password: '', realName: '', phone: '', email: '', roleCode: 'OWNER' })
const editForm = reactive({ realName: '', phone: '', email: '', remark: '', roleCodes: [] })

const createRules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  password: [{ required: true, min: 6, message: '密码至少 6 位', trigger: 'blur' }],
  roleCode: [{ required: true, message: '请选择角色', trigger: 'change' }]
}

onMounted(async () => {
  roles.value = await listRoles()
  await load()
})

async function load() {
  loading.value = true
  try {
    const data = await pageUsers(query)
    rows.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function openCreate() {
  Object.assign(createForm, { username: '', password: '', realName: '', phone: '', email: '', roleCode: 'OWNER' })
  createVisible.value = true
}

async function submitCreate() {
  await createRef.value.validate()
  await createUser({ ...createForm })
  ElMessage.success('创建成功')
  createVisible.value = false
  load()
}

function openEdit(row) {
  current.value = row
  Object.assign(editForm, {
    realName: row.realName || '',
    phone: row.phone || '',
    email: row.email || '',
    remark: '',
    roleCodes: [...(row.roles || [])]
  })
  editVisible.value = true
}

async function submitEdit() {
  await updateUser(current.value.id, {
    realName: editForm.realName, phone: editForm.phone, email: editForm.email, remark: editForm.remark
  })
  await assignRoles(current.value.id, { roleCodes: editForm.roleCodes })
  ElMessage.success('已保存')
  editVisible.value = false
  load()
}

async function changeStatus(row, value) {
  try {
    await updateUserStatus(row.id, { status: value })
    ElMessage.success(value === 1 ? '已启用' : '已禁用')
  } catch (e) {
    row.status = value === 1 ? 0 : 1
  }
}

async function resetPwd(row) {
  const { value } = await ElMessageBox.prompt(`为「${row.username}」设置新密码`, '重置密码', {
    inputPlaceholder: '至少 6 位',
    inputValidator: (v) => (v && v.length >= 6) || '密码至少 6 位'
  })
  await resetPassword(row.id, { password: value })
  ElMessage.success('密码已重置')
}

async function remove(row) {
  await ElMessageBox.confirm(`确定删除用户「${row.username}」？`, '删除用户', { type: 'warning' })
  await deleteUser(row.id)
  ElMessage.success('已删除')
  load()
}
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

.role-tag {
  margin-right: 4px;
}
</style>
