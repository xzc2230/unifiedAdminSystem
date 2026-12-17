<template>
  <div class="package-page" :class="{compact:compactList, 'apps-list':definition.domain==='apps'}">
    <a-card v-if="definition.domain === 'statistics'" title="统计汇总" size="small" class="summary-card">
      <a-form layout="inline" @submit.prevent="loadTotal">
        <a-form-item label="包名"><a-input v-model:value="totalQuery.packageCode" allowClear /></a-form-item>
        <a-form-item label="隐藏地区"><a-input v-model:value="totalQuery.subAreas" allowClear /></a-form-item>
        <a-form-item><a-space><a-button type="primary" :loading="totalLoading" @click="loadTotal">查询汇总</a-button><a-button @click="resetTotal">重置汇总</a-button></a-space></a-form-item>
      </a-form>
      <a-alert v-if="totalError" :message="totalError" type="error" />
      <a-row :gutter="24" class="totals"><a-col :span="6"><a-statistic title="包数量" :value="totals.totalPackage ?? '—'" /></a-col><a-col :span="6"><a-statistic title="注册总数" :value="totals.totalRegister ?? '—'" /></a-col><a-col :span="6"><a-statistic title="充值次数" :value="totals.totalPayment ?? '—'" /></a-col><a-col :span="6"><a-statistic title="充值金额" :value="totals.totalMoney ?? '—'" :precision="2" /></a-col></a-row>
    </a-card>
    <BasicTable @register="registerTable">
      <template #tableTitle>
        <div v-if="compactList" class="list-actions">
          <a-button v-if="definition.add !== false" v-auth="permission('add')" type="primary" @click="openEditor()">{{ definition.domain === 'domains' ? '批量新增' : '新增' }}</a-button>
          <a-button v-if="definition.domain === 'domains'" v-auth="permission('query')" @click="copyVisibleNameservers">复制 NS</a-button>
          <a-button v-if="definition.export !== false" v-auth="permission('export')" :loading="exporting" @click="exportRows">导出</a-button>
          <a-button v-auth="permission('remove')" danger :disabled="!canRemoveSelected" @click="confirmRemove(selected)">批量删除</a-button>
          <a-button v-if="definition.domain === 'request-logs'" v-auth="permission('clean')" danger @click="confirmClean">清理日志</a-button>
        </div>
        <template v-else>
          <span>{{ definition.title }}</span>
          <a-button v-if="definition.add !== false" v-auth="permission('add')" type="primary" @click="openEditor()">新增</a-button>
          <a-button v-if="definition.export !== false" v-auth="permission('export')" :loading="exporting" @click="exportRows">导出</a-button>
        </template>
      </template>
      <template #toolbar>
        <template v-if="!compactList">
          <a-button v-auth="permission('remove')" danger :disabled="!canRemoveSelected" @click="confirmRemove(selected)">批量删除</a-button>
          <a-button v-if="definition.domain === 'request-logs'" v-auth="permission('clean')" danger @click="confirmClean">清理日志</a-button>
        </template>
      </template>
      <template #tableTop>
        <a-alert v-if="!compactList && selected.length" type="info" show-icon>
          <template #message>
            <span>已选中 {{ selected.length }} 条记录</span>
            <a-divider type="vertical" />
            <a @click="clearSelection">清空</a>
          </template>
        </a-alert>
        <span v-else></span>
      </template>
      <template #bodyCell="{column,record,text}">
        <template v-if="column.key === 'action'"><a-space class="row-actions" :size="10">
          <a v-if="definition.domain !== 'apps'" v-auth="permission('query')" @click="showDetail(record)">详情</a>
          <a v-if="definition.edit !== false && (definition.domain === 'apps' ? canEditApp : hasPermission(permission('edit')))" @click="openEditor(record)">{{ definition.domain === 'apps' ? '修改' : '编辑' }}</a>
          <a v-if="canManageRow(record)" v-auth="permission('remove')" @click="confirmRemove([record[idKey]],record)">删除</a>
          <a v-if="definition.domain === 'apps' && canManageRow(record)" v-auth="permission('transfer')" @click="openSharing(record)">转移</a>
          <a v-if="definition.domain === 'apps' && canManageRow(record)" v-auth="'package:risk:query'" @click="openAuto(record)">自动拉黑</a>
        </a-space></template>
        <a-image v-else-if="['appIcon','appAdvertising','notifyIcon','headPortraitUrl'].includes(column.dataIndex) && text" :src="fileUrl(String(text).split(',')[0])" :width="40" :height="40" />
        <a-tooltip v-else-if="showHover(column, record, text)" placement="topLeft" :overlayClassName="column.dataIndex === 'reqParams' ? 'cell-preview-overlay is-wide' : 'cell-preview-overlay'">
          <template #title><pre class="cell-preview-body">{{ hoverText(column, record, text) }}</pre><a @click="copyValue(hoverCopy(column, record, text))">复制</a></template>
          <span class="cell-preview-trigger">
            <a v-if="column.dataIndex === 'storeUrl' && marketLink(record)" :href="marketLink(record).href" target="_blank" rel="noopener noreferrer">{{ marketLink(record).label }}</a>
            <template v-else-if="column.dataIndex === 'paymentTotal'">{{ money(text) }}</template>
            <a-tag v-else-if="definition.domain === 'apps' && column.dataIndex === 'platform'" :color="text === 'ios' ? 'blue' : 'green'">{{ displayValue(column.dataIndex, text) || '安卓' }}</a-tag>
            <a-tag v-else-if="definition.domain === 'apps' && column.dataIndex === 'status'" :color="appStatusColor(text)">{{ displayValue(column.dataIndex, text) || '—' }}</a-tag>
            <a-tag v-else-if="definition.domain === 'apps' && ['whetherRestrict','whetherUs'].includes(column.dataIndex)" :color="Number(text) === 1 ? 'orange' : 'default'">{{ appSwitchLabel(column.dataIndex, text) }}</a-tag>
            <span v-else-if="definition.domain === 'apps' && column.dataIndex === 'appleAppId'" class="apple-id">{{ appleIdText(record, text) }}</span>
            <a-tag v-else-if="definition.domain === 'store' && column.dataIndex === 'status'" :color="storeStatusColor(storeStatusLabel(record, text))">{{ storeStatusLabel(record, text) || '—' }}</a-tag>
            <template v-else>{{ displayValue(column.dataIndex, text) }}</template>
          </span>
        </a-tooltip>
        <a v-else-if="column.dataIndex === 'storeUrl' && marketLink(record)" :href="marketLink(record).href" target="_blank" rel="noopener noreferrer">{{ marketLink(record).label }}</a>
        <a v-else-if="column.dataIndex === 'appHost' && definition.domain === 'pwa' && record.appHost && record.appSub" :href="promotionUrl(record)" target="_blank" rel="noopener noreferrer">{{ promotionUrl(record) }}</a>
        <template v-else-if="column.dataIndex === 'paymentTotal'">{{ money(text) }}</template>
        <a-tooltip v-else-if="definition.domain === 'request-logs' && column.dataIndex === 'reqParams'" placement="topLeft"><template #title><pre class="detail-value">{{ prettyJson(text) }}</pre><a @click="copyValue(text)">复制</a></template><span>{{ text }}</span></a-tooltip>
        <a-tag v-else-if="definition.domain === 'apps' && column.dataIndex === 'platform'" :color="text === 'ios' ? 'blue' : 'green'">{{ displayValue(column.dataIndex, text) || '安卓' }}</a-tag>
        <a-tag v-else-if="definition.domain === 'apps' && column.dataIndex === 'status'" :color="appStatusColor(text)">{{ displayValue(column.dataIndex, text) || '—' }}</a-tag>
        <a-tag v-else-if="definition.domain === 'apps' && ['whetherRestrict','whetherUs'].includes(column.dataIndex)" :color="Number(text) === 1 ? 'orange' : 'default'">{{ appSwitchLabel(column.dataIndex, text) }}</a-tag>
        <span v-else-if="definition.domain === 'apps' && column.dataIndex === 'appleAppId'" class="apple-id">{{ appleIdText(record, text) }}</span>
        <a-tooltip v-else-if="fieldsByKey[column.dataIndex] && fieldsByKey[column.dataIndex].dict && dictRemark(column.dataIndex,text)" :title="dictRemark(column.dataIndex,text)">{{ displayValue(column.dataIndex,text) }}</a-tooltip>
        <a-tag v-else-if="definition.domain === 'store' && column.dataIndex === 'status'" :color="storeStatusColor(storeStatusLabel(record, text))">{{ storeStatusLabel(record, text) || '—' }}</a-tag>
        <template v-else-if="definition.domain === 'domains' && column.dataIndex === 'status'">
          <div class="domain-status">
            <a-tag :color="domainStatusColor(text)">{{ displayValue(column.dataIndex, text) || '—' }}</a-tag>
            <div v-if="text === 'pending' && record.nameservers" class="domain-ns">{{ String(record.nameservers).split(',').join('\n') }}</div>
            <div v-else-if="text === 'failed' && record.errorMessage" class="domain-ns">{{ record.errorMessage }}</div>
          </div>
        </template>
        <template v-else-if="fieldsByKey[column.dataIndex]">{{ displayValue(column.dataIndex,text) }}</template>
      </template>
    </BasicTable>
    <a-modal v-model:open="editorOpen" :title="editorTitle"
      :width="editorShell ? 960 : definition.domain === 'pwa' ? 1000 : 850"
      :wrapClassName="editorShell ? 'app-editor-modal' : undefined"
      :bodyStyle="editorShell ? { maxHeight: 'calc(100dvh - 200px)', overflowY: 'auto', padding: '20px 24px', background: 'var(--app-editor-background, #f5f7fa)' } : undefined"
      :okText="definition.domain === 'apps' ? '保存应用' : definition.domain === 'domains' ? (domainBatch.length ? '完成' : '开始接入') : definition.domain === 'store' ? '保存' : undefined"
      :cancelText="editorShell ? '取消' : undefined"
      :confirmLoading="saving" :maskClosable="false" destroyOnClose @ok="save">
      <a-alert v-if="definition.domain === 'notifications' && editId == null" type="info" message="保存后将向所选应用发送通知；发送结果以服务器实际响应为准。" showIcon class="notice" />
      <a-form ref="editorForm" :model="model" layout="vertical">
        <AppEditor v-if="definition.domain === 'apps'" :model="model" :fields="editableFields" :optionsFor="optionsFor" :editing="editId != null" @update-field="setField" />
        <div v-else-if="definition.domain === 'store'" class="record-editor">
          <section class="editor-section">
            <header class="section-heading">
              <div><h3>上架信息</h3><p>填写包名、上架状态和通知邮箱</p></div>
              <span class="section-caption">带 * 的为必填项</span>
            </header>
            <div class="field-grid">
              <a-form-item v-for="field in storeEditorFields" :key="field.key" :class="{ 'full-width': field.type === 'textarea' }" :label="field.label" :name="field.key" :rules="storeFieldRules(field)">
                <PackageField :field="field" :value="model[field.key]" :options="optionsFor(field)" :domain="definition.domain" :disabled="Boolean(field.readonly || field.immutable && editId != null)" @update:value="setField(field,$event)" />
              </a-form-item>
            </div>
          </section>
        </div>
        <div v-else-if="definition.domain === 'domains'" class="record-editor">
          <section class="editor-section" aria-labelledby="domain-basic-heading">
            <header class="section-heading">
              <div><h3 id="domain-basic-heading">域名信息</h3><p>一次接入多个注册一级域名</p></div>
              <span class="section-caption">带 * 的为必填项</span>
            </header>
            <a-form-item label="域名" name="apexText" :rules="domainBatch.length ? [] : [{required:true,whitespace:true,message:'请填写域名'}]" extra="可用空格、回车或从 Excel 粘贴多行。只填写注册一级域名，不要带 www、协议或子域名。一次最多 50 个。">
              <a-textarea :value="model.apexText" :rows="8" :disabled="domainBatch.length > 0" placeholder="每行一个域名，也可用空格分隔" @update:value="model.apexText = $event" />
            </a-form-item>
          </section>
          <section v-if="domainBatch.length" class="editor-section domain-batch-result" aria-labelledby="domain-batch-heading">
            <header class="section-heading">
              <div><h3 id="domain-batch-heading">接入结果</h3><p>把下面的 NS 填到域名注册商</p></div>
              <a-button size="small" @click="copyBatchNameservers">复制全部 NS</a-button>
            </header>
            <ul class="domain-batch-list">
              <li v-for="(item, index) in domainBatch" :key="`${item.apex}-${index}`">
                <span>{{ item.nameservers ? formatDomainNameservers([item]) : item.apex }}</span>
                <span v-if="item.error" class="domain-batch-error">{{ item.error }}</span>
              </li>
            </ul>
          </section>
        </div>
        <a-row v-else :gutter="20">
          <a-col v-for="field in editableFields" :key="field.key" :xs="24" :md="field.type === 'textarea' || field.key === 'appAdvertising' ? 24 : 12">
            <a-form-item :label="field.label" :name="field.key" :rules="field.required ? [{required:true,message:`请填写${field.label}`}] : []">
              <PackageField :field="field" :value="model[field.key]" :options="optionsFor(field)" :domain="definition.domain" :disabled="Boolean(field.readonly || field.immutable && editId != null)" @update:value="setField(field,$event)" />
            </a-form-item>
          </a-col>
        </a-row>
        <PwaEditor v-if="editorOpen && definition.domain === 'pwa'" ref="pwaEditor" :key="editorVersion" :value="model" :hosts="dicts.load_host || []" :appType="definition.appType!" />
      </a-form>
    </a-modal>
    <a-drawer v-model:open="detailOpen" :title="`${definition.title}详情`" width="760">
      <a-descriptions bordered :column="1"><a-descriptions-item v-for="field in detailFields" :key="field.key" :label="field.label"><pre class="detail-value">{{ displayDetail(detail[field.key]) }}</pre></a-descriptions-item></a-descriptions>
    </a-drawer>
    <AppSharingModal v-if="definition.domain === 'apps'" ref="sharingModal" @success="refresh" />
    <a-modal v-model:open="autoOpen" title="自动拉黑" :width="960" wrapClassName="app-editor-modal" :bodyStyle="{ maxHeight: 'calc(100dvh - 200px)', overflowY: 'auto', padding: '20px 24px', background: 'var(--app-editor-background, #f5f7fa)' }" :maskClosable="false">
      <div class="record-editor">
        <section class="editor-section auto-blacklist" aria-labelledby="auto-blacklist-heading">
          <header class="section-heading">
            <div>
              <h3 id="auto-blacklist-heading">拉黑记录</h3>
              <p>{{ autoPkg }} 当前被自动拉黑的 GAID 和 AID</p>
            </div>
            <span class="section-caption">共 {{ autoRows.length }} 条</span>
          </header>
          <div class="auto-filter">
            <span>类型</span>
            <a-select v-model:value="autoType" allowClear placeholder="全部类型" :options="[{value:'gaid',label:'GAID'},{value:'aid',label:'AID'}]" @change="loadAuto" />
            <a-button :loading="autoLoading" @click="loadAuto">刷新</a-button>
          </div>
          <a-table class="auto-table" :columns="autoColumns" :dataSource="autoRows" :loading="autoLoading" :rowKey="row => `${row.type}:${row.value}`" :pagination="false" :locale="{ emptyText: '暂无自动拉黑记录' }">
            <template #bodyCell="{ column, record }">
              <a-tag v-if="column.dataIndex === 'type'" :color="record.type === 'gaid' ? 'blue' : 'green'">{{ record.type === 'gaid' ? 'GAID' : 'AID' }}</a-tag>
              <span v-else-if="column.dataIndex === 'value'" class="auto-value">{{ record.value }}</span>
              <span v-else-if="column.dataIndex === 'reason'">{{ record.reason || '—' }}</span>
              <a v-else-if="column.key === 'action'" v-auth="'package:risk:remove'" class="auto-release" @click="removeAuto(record)">解除拉黑</a>
            </template>
          </a-table>
        </section>
      </div>
      <template #footer>
        <a-button @click="autoOpen = false">关闭</a-button>
      </template>
    </a-modal>
  </div>
</template>
<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, reactive, ref } from 'vue';
import { useCachedPageRefresh } from '/@/hooks/web/useCachedPageRefresh';
import { usePermissionStore } from '/@/store/modules/permission';
import { autoBlacklist,removeAutoBlacklist } from '/@/api/packagemanagement/dev';
import { APP_STATUS_OPTIONS,EDIT_FIELDS,canAppField,appEditPayload,appFieldRequired,formatDomainNameservers,prettyJson } from '../package-dev.mjs';
import { message, Modal } from 'ant-design-vue';
import { copyTextToClipboard } from '/@/hooks/web/useCopyToClipboard';
import { BasicTable,useTable } from '/@/components/Table';
import { initDictOptions } from '/@/utils/dict/JDictSelectUtil';
import { useGlobSetting } from '/@/hooks/setting';
  import { usePermission } from '/@/hooks/web/usePermission';
  import { useUserStore } from '/@/store/modules/user';
import { packageApi,allPwa,statisticsTotal,cleanLogs,batchDomains } from '/@/api/packagemanagement';
import type { PackageDefinition,PackageField as PackageFieldSpec,PackageId,PackageOption } from '/@/types/packagemanagement';
import { APP_AREA_OPTIONS, countryLabel, countryCode } from '../package-regions.mjs';
import { fromAreas,toAreas,legacyImageUrl } from '../package-conversions.mjs';
const toProviders=(value:any)=>[...new Set((Array.isArray(value)?value:String(value||'').split(',')).map(item=>String(item||'').trim().toLowerCase()).filter(item=>['google','apple','meta','facebook','tiktok'].includes(item)))];
const fromProviders=(value:any)=>toProviders(value).join(',');
const PackageField = defineAsyncComponent(() => import('./PackageField.vue'));
const PwaEditor = defineAsyncComponent(() => import('./PwaEditor.vue'));
const AppEditor = defineAsyncComponent(() => import('./AppEditor.vue'));
import AppSharingModal from './AppSharingModal.vue';
const props=defineProps<{definition:PackageDefinition}>();
const definition=props.definition;
const freshness=useCachedPageRefresh(async()=>{
  const rows=await reload();
  if(rows===undefined) throw new Error('列表刷新失败');
  if(definition.domain==='statistics') await loadTotal();
}, ['request-logs','event-history','event-errors','app-events','landing-counts','statistics','store'].includes(definition.domain)?5_000:30_000);
const api=packageApi(definition.domain);
const {hasPermission}=usePermission();
const permissionStore=usePermissionStore();
const appPermissions=computed(()=>permissionStore.getPermCodeList as string[]);
const canEditApp=computed(()=>hasPermission('*:*:*') || EDIT_FIELDS.some(key=>canAppField(appPermissions.value,'edit',key)));
const permission=(action:string)=>`package:${definition.domain}:${action}`;
const idKey=definition.key || 'id';
const dicts=reactive<Record<string,PackageOption[]>>({});
const parentApps=ref<Record<string,any>[]>([]);
const selected=ref<PackageId[]>([]);
const selectedRows=ref<Record<string,any>[]>([]);
const sharingModal=ref<InstanceType<typeof AppSharingModal>>();
const roleAllows=(action:string)=>hasPermission(permission(action)) || hasPermission('*:*:*');
const canManageRow=(row:Record<string,any>)=>definition.domain!=='apps' || row?.canManage===true;
const manageableSelection=computed(()=>selected.value.length>0 && selected.value.every(id=>{
  const row=selectedRows.value.find(row=>String(row[idKey])===String(id));
  return row && canManageRow(row);
}));
const canRemoveSelected=computed(()=>roleAllows('remove') && (definition.domain==='apps'?manageableSelection.value:selected.value.length>0));
function clearSelection(){selected.value=[];selectedRows.value=[];clearSelectedRowKeys();}
function openSharing(record?:Record<string,any>) {
  if(!roleAllows('transfer') || !record || !canManageRow(record)) return;
  sharingModal.value?.open([{id:record[idKey],canManage:record.canManage}]);
}
const lastFilters=ref<Record<string,any>>({});
const editorOpen=ref(false),detailOpen=ref(false),saving=ref(false),exporting=ref(false);
const editId=ref<PackageId>();
const editorVersion=ref(0);
const model=reactive<Record<string,any>>({});
const initialAppModel=ref<Record<string,any>>({}),dirtyAppFields=ref(new Set<string>());
const detail=ref<Record<string,any>>({});
const editorForm=ref(),pwaEditor=ref();
const fieldsByKey=Object.fromEntries(definition.fields.map(f=>[f.key,f]));
const editableFields=computed(()=>definition.fields.filter(f=>(!f.readonly || definition.domain === 'apps' && f.key === 'userName' && editId.value == null || definition.domain === 'notifications' && ['appName','appIcon','appHost'].includes(f.key)) && (definition.domain !== 'apps' || f.key === 'userName' || editId.value == null || canAppField(appPermissions.value,'edit',f.key))).map(f=>definition.domain==='apps'?{...f,required:appFieldRequired(f,editId.value!=null,canAppField(appPermissions.value,'query',f.key)||dirtyAppFields.value.has(f.key))}:f));
const storeEditorFields = computed(() => {
  if (editId.value != null) return editableFields.value;
  return definition.fields
    .filter((field) => !field.readonly || field.key === 'platform' || (field.key === 'appleAppId' && model.platform === 'ios'))
    .map((field) => ({ ...field, readonly: false }));
});
function storeFieldRules(field: PackageFieldSpec) {
  if (field.key === 'appleAppId') return [{ pattern: /^\s*[0-9]*\s*$/, message: 'Apple ID 必须是数字' }];
  if (field.key === 'platform') return [{ required: true, message: '请选择平台' }];
  return field.required ? [{ required: true, message: `请填写${field.label}` }] : [];
}
const detailFields=computed(()=>[...definition.fields.filter(f=>!['startReqTime','endReqTime'].includes(f.key)),...Object.keys(detail.value).filter(k=>!fieldsByKey[k]).map(key=>({key,label:({id:'编号',eventId:'事件编号',reviewsId:'评论编号',tags:'标签',score:'评分分布',reviewsRecords:'评论集合',appCode:'推广码',appSub:'域名后缀',appType:'应用类型',userId:'归属用户',userName:'归属用户名称',createTime:'创建时间',updateTime:'更新时间',updateDate:'更新时间'} as Record<string,string>)[key] || key}))].filter(f=>f.key!=='canManage' && !((definition.domain==='apps') && ['userName','userId'].includes(f.key)) && (definition.domain!=='apps'||canAppField(appPermissions.value,'query',f.key))));
function optionsFor(field:PackageFieldSpec):PackageOption[] {
  if(field.dict==='app_area') {
    const rows=dicts.app_area?.length?dicts.app_area:APP_AREA_OPTIONS;
    return [...new Map(rows.map(row=>[countryCode(row.value),{...row,value:countryCode(row.value),label:APP_AREA_OPTIONS.find(option=>option.value===countryCode(row.value))?.label || row.label}])).values()];
  }
  if(field.key==='status' && definition.domain==='apps') return [...APP_STATUS_OPTIONS];
  if(field.key==='platform' && definition.domain==='store') return field.options || [];
  if(field.key==='status' && definition.domain==='store') return [{value:0,label:'待上架'},{value:1,label:'已上架'},{value:2,label:'已下架'}];
  if(field.type==='parent') return parentApps.value.map(v=>({value:v.id,label:`${v.appName} (${v.appHost || v.id})`}));
  return dicts[field.dict || ''] || [];
}
function displayValue(key:string,value:any) {
  const field=fieldsByKey[key];
  if(field?.dict==='app_area') return toAreas(value).map(code=>optionsFor(field).find(option=>String(option.value)===code)?.label || countryLabel(code)).join(', ');
  if(field?.dict || definition.domain==='store' && key==='status') return String(value ?? '').split(',').map(v=>optionsFor(field).find(o=>String(o.value)===v)?.label || v).join(', ');
  if(field?.options?.length) return String(value ?? '').split(',').map(item=>item.trim()).filter(Boolean).map(item=>field.options.find(option=>String(option.value)===item)?.label || item).join(', ') || value;
  return value;
}
function displayDetail(value:any) { return prettyJson(value); }
function dictRemark(key:string,value:any){return optionsFor(fieldsByKey[key]).find(o=>String(o.value)===String(value))?.remark || '';}
const hoverFields:Record<string,string[]>={apps:['url','mark'],store:['storeUrl','failReason'],'request-logs':['reqPath','reqParams','errorMsg']};
function showHover(column:any, record:Record<string,any>, text:any) {
  return (hoverFields[definition.domain] || []).includes(column?.dataIndex) && hoverText(column, record, text) !== '';
}
function hoverText(column:any, record:Record<string,any>, text:any) {
  const key = column?.dataIndex;
  if (!key || !(hoverFields[definition.domain] || []).includes(key)) return '';
  if (definition.domain === 'request-logs' && ['reqParams','errorMsg'].includes(key)) {
    const pretty = prettyJson(text);
    return pretty === '—' ? '' : pretty;
  }
  if (key === 'storeUrl') return marketLink(record)?.href || '';
  if (definition.domain === 'store' && key === 'status') {
    const shown = record.productStatus || displayValue(key, text);
    return shown == null || shown === '' ? '' : String(shown);
  }
  if (definition.domain === 'apps' && key === 'platform') return String(displayValue(key, text) || '安卓');
  if (definition.domain === 'apps' && key === 'status') return String(displayValue(key, text) || '—');
  if (definition.domain === 'apps' && ['whetherRestrict','whetherUs'].includes(key)) return appSwitchLabel(key, text);
  if (definition.domain === 'apps' && key === 'appleAppId') return appleIdText(record, text);
  const shown = displayValue(key, text);
  return shown == null || shown === '' ? '' : String(shown);
}
function hoverCopy(column:any, record:Record<string,any>, text:any) {
  if (definition.domain === 'request-logs' && text != null && text !== '') return typeof text === 'string' ? text : prettyJson(text);
  return hoverText(column, record, text);
}
async function copyValue(value:any){try{if(!copyTextToClipboard(typeof value==='string'?value:prettyJson(value)))throw new Error('copy');message.success('已复制');}catch{message.error('复制失败，请手动复制');}}
const backend=useGlobSetting().domainUrl;
const fileUrl=(value:string)=>legacyImageUrl(value,backend);
function marketLink(record:Record<string,any>) {
  const stored=String(record?.storeUrl || '');
  const platform=String(record?.platform || '').toLowerCase();
  const appleId=String(record?.appleAppId || '').trim();
  const region=String(record?.storeRegion || 'us').trim().toLowerCase();
  if(platform==='ios' || /^https:\/\/apps\.apple\.com\//i.test(stored)) {
    const href=/^https:\/\/apps\.apple\.com\//i.test(stored)?stored:(/^[0-9]+$/.test(appleId) && /^[a-z]{2}$/.test(region)?`https://apps.apple.com/${region}/app/id${appleId}`:'');
    return href?{href,label:'App Store'}:null;
  }
  const pkg=String(record?.packageCode || '').trim();
  const href=/^https:\/\/play\.google\.com\//i.test(stored)?stored:(pkg?`https://play.google.com/store/apps/details?id=${encodeURIComponent(pkg)}`:'');
  return href?{href,label:'Google Play'}:null;
}
const promotionUrl=(row:any)=>`https://${row.appHost}${row.appSub}/?pZoneID=${encodeURIComponent(row.appCode || '')}`;
const money=(value:any)=>value == null ? '0.00' : Number(value).toFixed(2);
const todayInShanghai=()=>new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date());
const storeStatusOptions=[{value:0,label:'待上架'},{value:1,label:'已上架'},{value:2,label:'已下架'},{value:'ios:预购',label:'预购'}];
const compactList=['apps','store','request-logs','domains'].includes(definition.domain);
const editorShell=['apps','store','domains'].includes(definition.domain);
const editorTitle=computed(()=>definition.domain==='apps'?`${editId.value==null?'新增':'修改'}应用`:definition.domain==='domains'?'批量新增域名':`${editId.value==null?'新增':'编辑'}${definition.title}`);
const domainBatch=ref<Array<{apex:string;status?:string;nameservers?:string;error?:string}>>([]);
function domainStatusColor(value:any){return ({pending:'gold',ready:'green',failed:'red'} as Record<string,string>)[String(value)] || 'default';}
const compactCol={style:{width:'auto',flex:'0 0 auto'}};
const schemas=definition.filters.filter(key=>definition.domain!=='request-logs'||!['startReqTime','endReqTime'].includes(key)).filter(key=>definition.domain!=='apps'||canAppField(appPermissions.value,'query',key)).map(key=>{
  const f=fieldsByKey[key];
  const storeStatus=key==='status'&&definition.domain==='store';
  const appPlatform=key==='platform'&&definition.domain==='apps';
  const componentProps=appPlatform?{allowClear:true,placeholder:'全部',options:f?.options}
    :f?.type==='date'||f?.type==='datetime'?{valueFormat:f.type==='date'?'YYYY-MM-DD':'YYYY-MM-DD HH:mm:ss',showTime:f.type==='datetime'}:storeStatus?{mode:'multiple',allowClear:true,maxTagCount:1,options:storeStatusOptions}:key==='reqHost'?{placeholder:'支持模糊查询'}:{};
  return {field:key,label:f?.label || key,component:f?.type==='date' || f?.type==='datetime'?'DatePicker':storeStatus||appPlatform?'Select':'Input',
    componentProps:compactList?{...componentProps,style:storeStatus?{width:'240px'}:{width:'180px'}}:componentProps,colProps:compactList?compactCol:{span:6}};
});
if(definition.domain==='request-logs'){
  const today=todayInShanghai();
  schemas.push({field:'reqDate',label:'日期',component:'RangePicker',defaultValue:[today,today],componentProps:{valueFormat:'YYYY-MM-DD',format:'YYYY-MM-DD',placeholder:['开始日期','结束日期'],style:{width:'240px'}},colProps:compactCol});
}
const appColumnWidths:Record<string,number>={appName:168,platform:88,appleAppId:132,packageCode:220,url:240,status:96,whetherRestrict:96,areas:180,whetherUs:100,blockedProviders:220,mark:180,updateDate:168};
function appStatusColor(value:any){return ({0:'default',1:'green',2:'blue',3:'gold'} as Record<string,string>)[String(value)] || 'default';}
function appSwitchLabel(key:string, text:any){if(text==null || text==='') return '关闭';const label=displayValue(key, text);if(label==null || label==='' || label==='0') return Number(text)===1?'开启':'关闭';return String(label);}
function appleIdText(record:Record<string,any>, text:any){if(record?.platform!=='ios')return '';const value=text==null?'':String(text).trim();return value;}
function storeStatusLabel(record:Record<string,any>, text:any){const shown=record?.productStatus || displayValue('status', text);return shown==null || shown===''?'':String(shown);}
function storeStatusColor(label:string){return ({'待上架':'gold','已上架':'green','已下架':'red','预购':'blue'} as Record<string,string>)[label] || 'default';}
const columns=(definition.columns || definition.fields.map(f=>f.key).filter(k=>!['startReqTime','endReqTime'].includes(k))).filter(key=>definition.domain!=='apps'||key!=='applicationCode'&&canAppField(appPermissions.value,'query',key)).map(key=>({title:fieldsByKey[key]?.label || key,dataIndex:key,key,align:definition.domain==='domains'&&key==='status'?'center':undefined,width:definition.domain==='apps'?appColumnWidths[key] || 140:definition.domain==='domains'&&key==='status'?240:['appName','packageCode','packageName','reqTime','apex'].includes(key)?180:150,ellipsis:!(definition.domain==='domains'&&key==='status')}));
const [registerTable,{reload,clearSelectedRowKeys,getDataSource}]=useTable({
  api:async params=>{const {pageNo,pageSize,...filters}=params;const query:Record<string,any>={...params};if(definition.domain==='store'&&Array.isArray(query.status)){const picked=query.status.filter((value:unknown)=>value!=null&&String(value)!=='');delete query.status;if(picked.length)query.statusQuery=picked.join(',');}lastFilters.value=filters;if(definition.domain==='apps'){selected.value=[];selectedRows.value=[];clearSelectedRowKeys();}return freshness.trackRequest(()=>api.list({...query,...(definition.appType!=null?{appType:definition.appType}:{})}));},
  columns,rowKey:idKey,bordered:true,showTableSetting:true,useSearchForm:true,size:definition.domain==='apps'?'small':'middle',
  formConfig:{schemas:schemas as any,labelWidth:compactList?80:100,showAdvancedButton:schemas.length>3,autoSubmitOnEnter:true,...(compactList?{actionColOptions:compactCol,rowProps:{gutter:8}}:{}),...(definition.domain==='request-logs'?{fieldMapToTime:[['reqDate',['startReqTime','endReqTime'],'YYYY-MM-DD 00:00:00']]}:{})},
  actionColumn:{title:'操作',key:'action',dataIndex:'action',width:definition.domain==='apps'?268:190,fixed:'right'},
  clickToRowSelect:!compactList,
  rowSelection:{type:'checkbox',onChange:(keys,rows)=>{selected.value=keys;selectedRows.value=rows || [];}},
});
async function loadChoices() {
  const codes=[...new Set(definition.fields.map(f=>f.dict).filter(Boolean))] as string[];
  await Promise.all(codes.map(async code=>{try {const rows=await initDictOptions(code);dicts[code]=(Array.isArray(rows)?rows:[]).map(v=>({value:['app_status','app_where'].includes(code)?Number(v.value):String(v.value),label:v.text || v.label || v.title,remark:v.remark || v.description || ''}));} catch {dicts[code]=[];}}));
}
function setField(field:PackageFieldSpec,value:any) {
  model[field.key]=value;
  if(definition.domain==='apps')dirtyAppFields.value.add(field.key);
  if(field.type==='parent') {const app=parentApps.value.find(v=>String(v.id)===String(value));for(const key of ['appName','appIcon','appHost']) model[key]=app?.[key];}
}
async function copyNameserverText(rows:Array<Record<string,any>>) {
  const text=formatDomainNameservers(rows);
  if(!text){message.warning('没有可复制的 NS');return;}
  await copyValue(text);
}
function copyVisibleNameservers() {
  const rows=selectedRows.value.length?selectedRows.value:(getDataSource() || []).filter((row:Record<string,any>)=>row.status==='pending');
  return copyNameserverText(rows);
}
function copyBatchNameservers() {return copyNameserverText(domainBatch.value);}
async function openEditor(record?:Record<string,any>) {
  domainBatch.value=[];
  // Load form components before opening so the first Save sees registered fields/refs.
  await Promise.all([import('./PackageField.vue'),...(definition.domain==='apps'?[import('./AppEditor.vue')]:[]),...(definition.domain==='pwa'?[import('./PwaEditor.vue')]:[])]);
  const data=record ? await api.detail(record[idKey]) : {};
  Object.keys(model).forEach(k=>delete model[k]);
  const defaults=definition.domain==='apps' && record?{}:{status:0,whetherRestrict:0,whetherUs:0,whetherUse:0,shunt:0,downloadCount:0,reviews:0,appEvent:'0',reviewsRecords:[],tags:'[]',score:'{}'};
  Object.assign(model,defaults,data);
  if(definition.domain==='store' && !record) model.platform='android';
  if(definition.domain==='apps' && !record) model.userName=useUserStore().getUserInfo?.username || '';
  if(!Array.isArray(model.reviewsRecords)) model.reviewsRecords=[];
  if(definition.domain==='statistics' && model.subAreas!=null) model.subAreas=countryCode(model.subAreas);
  if(definition.domain==='apps') {model.areas=toAreas(model.areas);model.blockedProviders=toProviders(model.blockedProviders);initialAppModel.value=JSON.parse(JSON.stringify(model));dirtyAppFields.value=new Set();}
  editId.value=record?.[idKey];
  if(definition.fields.some(f=>f.type==='parent')) {
    parentApps.value=[];
    if(hasPermission('package:pwa:query')) parentApps.value=await allPwa(definition.domain==='notifications'?{appType:0}:{});
  }
  editorVersion.value++;
  editorOpen.value=true;
}
async function save() {
  if(definition.domain==='domains') return saveDomains();
  await editorForm.value.validate();
  saving.value=true;
  try {
    const fields = definition.domain === 'store' ? storeEditorFields.value : editableFields.value;
    let payload=Object.fromEntries(fields.filter(f=>!f.readonly).map(f=>[f.key,model[f.key]]));
    if(definition.domain==='apps') {payload=appEditPayload(payload,appPermissions.value,editId.value!=null,initialAppModel.value,[...dirtyAppFields.value]);if('areas' in payload)payload.areas=fromAreas(payload.areas);if('blockedProviders' in payload)payload.blockedProviders=fromProviders(payload.blockedProviders);}
    if(definition.domain==='store') {const link=marketLink(model);if(link) payload.storeUrl=link.href;}
    if(definition.domain==='pwa') {const pwa=pwaEditor.value.payload();payload={...payload,appType:definition.appType,appSub:pwa.appSub,tags:pwa.tags,score:pwa.score,reviewsRecords:pwa.reviewsRecords};}
    await api.save(payload,editId.value);
    message.success(definition.domain==='notifications' && editId.value==null?'通知已提交发送':'保存成功');
    editorOpen.value=false;
    await refresh();
  } catch(error:any) {if(error?.message) message.error(error.message);} finally {saving.value=false;}
}
async function saveDomains() {
  if(domainBatch.value.length){editorOpen.value=false;return;}
  await editorForm.value.validate();
  saving.value=true;
  try {
    const result=await batchDomains(String(model.apexText || ''));
    domainBatch.value=Array.isArray(result?.items)?result.items:[];
    if(domainBatch.value.some(item=>item.nameservers)) await reload();
  } catch(error:any) {if(error?.message) message.error(error.message);} finally {saving.value=false;}
}
async function refresh() {selected.value=[];selectedRows.value=[];clearSelectedRowKeys();await reload();if(definition.domain==='statistics') await loadTotal();}
async function showDetail(record:any) {detail.value=await api.detail(record[idKey]);detailOpen.value=true;}
function confirmRemove(ids:PackageId[],record?:Record<string,any>) {
  const snapshot=[...ids];
  const allowed=()=>roleAllows('remove') && snapshot.length>0 && (definition.domain!=='apps' || snapshot.every(id=>{
    const row=record && String(record[idKey])===String(id)?record:selectedRows.value.find(row=>String(row[idKey])===String(id));
    return row && canManageRow(row);
  }));
  if(!allowed()) return;
  Modal.confirm({title:`确认删除 ${snapshot.length} 条记录？`,onOk:async()=>{if(!allowed())return;await api.remove(snapshot);message.success('删除成功');await refresh();}});
}
async function exportRows() {exporting.value=true;try{await api.export({...lastFilters.value,...(definition.appType!=null?{appType:definition.appType}:{})});}finally{exporting.value=false;}}
function confirmClean() {Modal.confirm({title:'确认删除全部请求日志？',content:'将删除当前账号可见的全部请求日志，不受列表筛选条件影响。此操作无法撤销。',onOk:async()=>{await cleanLogs({});message.success('日志已清理');await refresh();}});}
const totalQuery=reactive({packageCode:'',subAreas:''});
const totals=ref<Record<string,any>>({}),totalLoading=ref(false),totalError=ref('');
async function loadTotal(){totalLoading.value=true;totalError.value='';try{totals.value=await statisticsTotal({...totalQuery});}catch{totals.value={};totalError.value='汇总加载失败，请重试';}finally{totalLoading.value=false;}}
function resetTotal(){totalQuery.packageCode='';totalQuery.subAreas='';loadTotal();}
const autoOpen=ref(false),autoLoading=ref(false),autoPkg=ref(''),autoType=ref<string>(),autoRows=ref<any[]>([]);
const autoColumns=[{title:'类型',dataIndex:'type',width:110},{title:'标识',dataIndex:'value'},{title:'原因',dataIndex:'reason'},{title:'操作',key:'action',width:110}];
async function openAuto(row:any){if(!canManageRow(row) || !(hasPermission('package:risk:query') || hasPermission('*:*:*')))return;autoPkg.value=row.packageCode;autoType.value=undefined;autoRows.value=[];autoOpen.value=true;await loadAuto();}
async function loadAuto(){autoLoading.value=true;try{autoRows.value=await autoBlacklist(autoPkg.value,autoType.value);}finally{autoLoading.value=false;}}
function removeAuto(row:any){Modal.confirm({title:'解除该设备的自动拉黑？',onOk:async()=>{await removeAutoBlacklist(autoPkg.value,row.type,row.value);message.success('已解除');await loadAuto();}});}
onMounted(()=>{loadChoices();if(definition.domain==='statistics') loadTotal();});
</script>
<style scoped lang="less">
.package-page{padding:16px}.summary-card{margin-bottom:16px}.totals{margin-top:16px}.notice{margin-bottom:16px}.detail-value{white-space:pre-wrap;overflow-wrap:anywhere;margin:0;max-width:560px}.domain-status{display:flex;flex-direction:column;align-items:center;gap:4px;text-align:center}.domain-ns{color:#66758a;font-size:12px;line-height:18px;white-space:pre-line}
.domain-batch-result{margin-top:18px}.domain-batch-list{margin:0 0 20px;padding:0;list-style:none}.domain-batch-list li{display:flex;flex-direction:column;gap:2px;padding:8px 0;border-top:1px solid var(--editor-border);font-size:13px;line-height:20px;overflow-wrap:anywhere}.domain-batch-error{color:#cf1322;font-size:12px}
.package-page.compact{
  .list-actions{display:flex;justify-content:flex-start;gap:8px}
  :deep(.jeecg-basic-table-header__tableTitle){justify-content:flex-start}
  :deep(.jeecg-basic-table-form-container){padding:8px 8px 0}
  :deep(.jeecg-basic-table-form-container .ant-form){padding:8px 8px 0;margin-bottom:8px}
  :deep(.jeecg-basic-table-form-container .ant-form-item){margin-bottom:8px}
  :deep(.jeecg-basic-table-header__table-title-box + div){display:none}
}
.package-page.apps-list{
  .apple-id{font-variant-numeric:tabular-nums;letter-spacing:.02em}
  .row-actions{white-space:nowrap}
  :deep(.ant-tag){margin-inline-end:0;border-radius:4px;line-height:20px}
  :deep(.ant-table-tbody > tr > td){vertical-align:middle}
}
.cell-preview-trigger{display:inline-block;max-width:100%;overflow:hidden;text-overflow:ellipsis;vertical-align:bottom}
.record-editor{--editor-surface:#fff;--editor-border:#e4e9f0;--editor-text:#243247;--editor-muted:#66758a;color:var(--editor-text)}
.editor-section{padding:22px 24px 4px;border:1px solid var(--editor-border);border-radius:12px;background:var(--editor-surface)}
.section-heading{display:flex;align-items:flex-start;justify-content:space-between;gap:12px;margin-bottom:20px}
.section-heading h3{margin:0;font-size:15px;font-weight:600;line-height:24px}
.section-heading p{margin:4px 0 0;color:var(--editor-muted);font-size:12px;line-height:20px}
.section-caption{padding-top:3px;color:var(--editor-muted);font-size:12px;white-space:nowrap}
.field-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:0 22px}
.field-grid>*{min-width:0}
.full-width{grid-column:1 / -1}
.record-editor :deep(.ant-form-item){margin-bottom:20px}
.record-editor :deep(.ant-form-item-label){padding-bottom:6px}
.record-editor :deep(.ant-form-item-label>label){height:auto;color:var(--editor-text);font-size:13px;font-weight:500}
.record-editor :deep(.ant-input),
.record-editor :deep(.ant-input-affix-wrapper),
.record-editor :deep(.ant-input-number),
.record-editor :deep(.ant-select-selector){border-radius:6px}
.record-editor :deep(.ant-input-number){width:100%}
.auto-blacklist{padding-bottom:20px}
.auto-filter{display:flex;align-items:center;gap:12px;margin-bottom:16px;color:var(--editor-text);font-size:13px;font-weight:500}
.auto-filter :deep(.ant-select){width:180px}
.auto-filter :deep(.ant-select-selector),.auto-filter :deep(.ant-btn){border-radius:6px}
.auto-value{overflow-wrap:anywhere}
.auto-release{color:#cf1322}
@media (max-width:640px){.field-grid{grid-template-columns:minmax(0,1fr)}.editor-section{padding:16px 14px 0}}
</style>
<style lang="less">
  .app-editor-modal {
    .ant-modal { top: 40px; max-width: calc(100vw - 32px); padding-bottom: 24px; }
    .ant-modal-content { overflow: hidden; padding: 0; border-radius: 14px; }
    .ant-modal-header { margin: 0; padding: 20px 24px; border-bottom: 1px solid #e4e9f0; }
    .ant-modal-title { font-size: 17px; font-weight: 600; line-height: 24px; }
    .ant-modal-close { top: 19px; right: 20px; }
    .ant-modal-footer { margin: 0; padding: 14px 24px; border-top: 1px solid #e4e9f0; }
    .ant-modal-footer .ant-btn { min-width: 88px; height: 36px; border-radius: 6px; }
    .ant-modal-body { scrollbar-gutter: stable; }
    @media (max-width: 640px) {
      .ant-modal { top: 16px; max-width: calc(100vw - 20px); }
      .ant-modal-body { padding: 12px !important; max-height: calc(100dvh - 166px) !important; }
      .ant-modal-header { padding: 18px 20px; }
      .ant-modal-footer { padding: 12px 16px; }
    }
  }
  html[data-theme='dark'] .app-editor-modal {
    --app-editor-background: #141414;
    .ant-modal-header, .ant-modal-footer { border-color: #424242; }
  }
  html[data-theme='dark'] .record-editor {
    --editor-surface: #1f1f1f;
    --editor-border: #424242;
    --editor-text: #e5e7eb;
    --editor-muted: #a1aab8;
  }
  .ant-tooltip.cell-preview-overlay { max-width: min(960px, calc(100vw - 48px)) !important; }
  .ant-tooltip.cell-preview-overlay .ant-tooltip-inner { max-width: min(960px, calc(100vw - 48px)); }
  .ant-tooltip.cell-preview-overlay.is-wide { max-width: min(1200px, calc(100vw - 32px)) !important; }
  .ant-tooltip.cell-preview-overlay.is-wide .ant-tooltip-inner { max-width: min(1200px, calc(100vw - 32px)); }
  .cell-preview-body { max-width: 100%; max-height: min(640px, 72vh); margin: 0 0 8px; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
