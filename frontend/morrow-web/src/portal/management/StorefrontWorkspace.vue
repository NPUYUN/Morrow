<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { request, errorMessage, operationState } from '../../api/client'
import { adminRole, adminPath, siteStorageKey } from '../../lib/site'
import { uploadFile, fileApi } from '../../api/files'
import { useManagementPage } from './useManagementPage'
import { useSession } from '../../stores/session'
import './management.scss'
type Row = { imgId?: string; sectionId?: string; title: string; subtitle?: string; client: string; seq: number; version: number; status: string; startsAt: string; endsAt: string; type?: string; categoryId?: string; keyword?: string; spuIds?: string[]; limit?: number; fileId?: string; position?: string; linkType?: string; linkValue?: string }
const route=useRoute(),router=useRouter(),account=useSession()
const role=adminRole(route)
const resource=computed(()=>route.query.tab==='sections'?'sections':'banners')
const base=computed(()=>`/mall4cloud_multishop/${role==='merchant'?'m':'p'}/storefront/${resource.value}`)
const page=useManagementPage(role,'storefront:read',async (_session,ctx)=>request<{list:Row[]}>('GET',base.value,{expectedSession:ctx.token,signal:ctx.signal}))
const draft=ref<Row>(),busy=ref(false),notice=ref(''),ids=ref(''),uncertain=ref(false),readBack=ref(false), imageStatus=ref('')
const marker=()=>siteStorageKey(`storefront.${account.sessionId}.${resource.value}`)
watch(()=>[account.sessionId,resource.value],()=>{draft.value=undefined;notice.value='';uncertain.value=Boolean(sessionStorage.getItem(marker()));readBack.value=false;void page.load()},{immediate:true})
watch(page.data,rows=>{if(rows&&uncertain.value)readBack.value=true})
const local=(text:string)=>{const date=new Date(text);return Number.isFinite(date.getTime())?new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,16):''}
function edit(row?:Row){if(uncertain.value)return;draft.value=row?{...row,startsAt:local(row.startsAt),endsAt:local(row.endsAt)}:{title:'',client:'WEB',seq:0,version:0,status:'DRAFT',startsAt:'',endsAt:'',type:'SPU_LIST',limit:5,position:'HERO',linkType:'SPU'};ids.value=row?.spuIds?.join(',')||''}
async function upload(event:Event){const input=event.target as HTMLInputElement,file=input.files?.[0];input.value='';if(!file||busy.value||!draft.value)return;const snapshot=page.capture();busy.value=true;try{const uploaded=await uploadFile(file,'SHOP_BANNER','storefront-banner');if(page.isCurrent(snapshot)){draft.value!.fileId=uploaded.fileId;imageStatus.value=uploaded.status}}catch(reason){if(page.isCurrent(snapshot))notice.value=errorMessage(reason)}finally{busy.value=false}}
async function mutate(method:'POST'|'PUT',path:string,data:object){if(busy.value||uncertain.value)return;const snapshot=page.capture(),key=marker();if(!(await page.authorize('storefront:write',snapshot)))return;busy.value=true;notice.value='';sessionStorage.setItem(key,'pending');try{await request(method,path,{expectedSession:snapshot.token,data});if(page.isCurrent(snapshot)){sessionStorage.removeItem(key);draft.value=undefined;await page.load()}}catch(reason){if(page.isCurrent(snapshot)){if(operationState(reason)!=='REJECTED'){uncertain.value=true;readBack.value=false}else sessionStorage.removeItem(key);notice.value=errorMessage(reason)}}finally{busy.value=false}}
async function save(){const row=draft.value;if(!row)return;let startsAt:string,endsAt:string;try{startsAt=new Date(row.startsAt).toISOString();endsAt=new Date(row.endsAt).toISOString();if(endsAt<=startsAt)throw new Error()}catch{notice.value='请填写有效排期，结束时间须晚于开始时间。';return}
const common={title:row.title,client:row.client,seq:row.seq,startsAt,endsAt};const id=row.imgId||row.sectionId;let data:object;
if(resource.value==='sections'){data={...common,type:row.type,subtitle:row.subtitle||'',limit:row.limit,...(row.type==='SPU_LIST'?{spuIds:ids.value.split(/[,，\s]+/).filter(Boolean)}:row.type==='CATEGORY'?{categoryId:row.categoryId}:{keyword:row.keyword}),...(id?{sectionId:id,version:row.version}:{})}}
else data={...common,fileId:row.fileId,position:row.position,linkType:row.linkType||null,linkValue:row.linkType?row.linkValue:null,...(id?{imgId:id,version:row.version}:{})};await mutate(id?'PUT':'POST',base.value,data)}
async function refreshImage(){if(!draft.value?.fileId)return;const snapshot=page.capture();try{const result=await fileApi.get(draft.value.fileId);if(page.isCurrent(snapshot))imageStatus.value=result.status}catch(reason){notice.value=errorMessage(reason)}}
function acknowledge(){if(!readBack.value||page.loading.value||page.error.value)return;sessionStorage.removeItem(marker());uncertain.value=false}
function action(row:Row,verb:string){if(verb==='delete'&&!window.confirm(`删除“${row.title}”？`))return;void mutate('POST',`${base.value}/${row.imgId||row.sectionId}/${verb}`,{version:row.version})}
</script>
<template>
<section class="managed-page"><header class="managed-heading"><h1>首页运营</h1><nav><button class="button" @click="router.push({path:adminPath(role,'banners'),query:{tab:'banners'}})">Banner</button><button class="button" @click="router.push({path:adminPath(role,'banners'),query:{tab:'sections'}})">首页楼层</button></nav><button v-if="page.can('storefront:write')" class="button primary" :disabled="busy||uncertain" @click="edit()">新建</button></header>
<p v-if="notice" role="status">{{ notice }}</p><div v-if="uncertain" class="managed-panel"><p>上次操作结果待确认，请读取最新记录后核对。</p><button class="button" @click="page.load">重新读取</button><button class="button" :disabled="!readBack||page.loading.value||!!page.error.value" @click="acknowledge">已核对</button></div>
<p v-if="page.error.value" role="alert">{{ page.error.value }}</p><p v-if="page.loading.value">正在读取…</p>
<form v-if="draft" class="managed-panel" @submit.prevent="save"><label>标题<input v-model="draft.title" maxlength="100" required /></label><label>端别<select v-model="draft.client"><option>WEB</option><option>MINI</option></select></label><label>排序<input v-model.number="draft.seq" type="number" min="0" max="9999" required /></label><label>开始时间<input v-model="draft.startsAt" type="datetime-local" required /></label><label>结束时间<input v-model="draft.endsAt" type="datetime-local" required /></label>
<template v-if="resource==='sections'"><label>内容类型<select v-model="draft.type"><option value="SPU_LIST">人工选品</option><option value="CATEGORY">分类</option><option value="KEYWORD">关键词</option></select></label><label>副标题<input v-model="draft.subtitle" maxlength="200" /></label><label v-if="draft.type==='SPU_LIST'">商品编号（按展示顺序，逗号分隔）<input v-model="ids" required /></label><label v-else-if="draft.type==='CATEGORY'">分类编号<input v-model="draft.categoryId" required /></label><label v-else>关键词<input v-model="draft.keyword" maxlength="100" required /></label><label>商品数<input v-model.number="draft.limit" type="number" min="1" max="10" required /></label></template>
<template v-else><label>图片<input type="file" accept="image/*" :disabled="busy" @change="upload" /></label><p v-if="draft.fileId">已选择图片 {{ draft.fileId }} {{ imageStatus }} <button class="button" type="button" @click="refreshImage">查询校验状态</button></p><label>位置<select v-model="draft.position"><option>HERO</option><option>SIDE_A</option><option>SIDE_B</option><option>FLOOR</option></select></label><label>跳转<select v-model="draft.linkType"><option value="">无跳转</option><option value="SPU">商品</option><option value="CATEGORY">分类</option><option value="URL">允许的 HTTPS 地址</option></select></label><label v-if="draft.linkType">目标<input v-model="draft.linkValue" required /></label></template>
<button class="button primary" :disabled="busy||uncertain||!page.can('storefront:write')">保存草稿</button><button class="button" type="button" @click="draft=undefined">取消</button></form>
<div class="managed-panel"><article v-for="row in page.data.value?.list||[]" :key="row.imgId||row.sectionId"><h2>{{ row.title }}</h2><p>{{ row.client }} · {{ row.status }} · 版本 {{ row.version }}</p><div v-if="page.can('storefront:write')"><button class="button" :disabled="busy||uncertain" @click="edit(row)">编辑</button><button class="button" :disabled="busy||uncertain" @click="action(row,'publish')">发布</button><button class="button" :disabled="busy||uncertain" @click="action(row,'disable')">停用</button><button class="button" :disabled="busy||uncertain" @click="action(row,'delete')">删除</button></div></article></div>
</section>
</template>
<style scoped>form{display:grid;gap:16px}label{display:grid;gap:6px}article{padding:20px 0;border-bottom:1px solid var(--line,#ddd)}nav{display:flex;gap:8px}</style>
