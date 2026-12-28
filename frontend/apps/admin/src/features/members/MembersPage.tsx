import { useState } from 'react';
import {
  App as AntApp,
  Button,
  ModalForm,
  PagedTable,
  PlusOutlined,
  Popconfirm,
  ProFormSelect,
  ProFormText,
  Tag,
  type ProColumns,
} from '@plugento/ui';
import { fetchPaged } from '../../shared/api';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { BulkActionBar, ListPanel } from '../../shared/ui';
import { membersApi } from './api';
import type { MemberForm, MemberView } from './types';

export default function MembersPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [reloadKey, setReloadKey] = useState(0);
  const [selectedIds, setSelectedIds] = useState<number[]>([]);
  const reload = () => setReloadKey((key) => key + 1);

  async function deleteMember(id: number) {
    try {
      await membersApi.remove(id);
      message.success('成员已移除');
      reload();
    } catch (e) {
      message.error(errorText(e, '删除失败'));
    }
  }

  async function removeSelected() {
    const results = await Promise.allSettled(selectedIds.map((id) => membersApi.remove(id)));
    const ok = results.filter((result) => result.status === 'fulfilled').length;
    const failed = results.length - ok;
    if (failed === 0) message.success(`已移除 ${ok} 个成员`);
    else if (ok > 0) message.warning(`已移除 ${ok} 个，${failed} 个失败`);
    else message.error('移除失败');
    setSelectedIds([]);
    reload();
  }

  const memberColumns: ProColumns<MemberView>[] = [
    { title: 'ID', dataIndex: 'id', width: 80 },
    { title: '用户名', dataIndex: 'username', width: 180, ellipsis: true },
    { title: '显示名', dataIndex: 'displayName', ellipsis: true },
    {
      title: '角色',
      dataIndex: 'role',
      width: 120,
      render: (_, record) => <Tag color={record.role === 'ADMIN' ? 'blue' : 'default'}>{record.role}</Tag>,
    },
    {
      title: '操作',
      valueType: 'option',
      width: 100,
      render: (_, record) => (
        <Popconfirm title="确认移除这个成员？" onConfirm={() => void deleteMember(record.id)}>
          <Button size="small" danger type="link">
            移除
          </Button>
        </Popconfirm>
      ),
    },
  ];

  return (
    <ListPanel
      title="成员列表"
      hint="ADMIN 可访问管理端全部功能，MEMBER 仅使用工作台"
      extra={
        <ModalForm<MemberForm>
          title="新增成员"
          width={480}
          initialValues={{ role: 'MEMBER' }}
          trigger={
            <Button type="primary" icon={<PlusOutlined />}>
              新增成员
            </Button>
          }
          onFinish={async (values) => {
            try {
              await membersApi.create(values);
              message.success('成员已新增');
              reload();
              return true;
            } catch (e) {
              message.error(errorText(e, '创建失败'));
              return false;
            }
          }}
        >
          <ProFormText name="username" label="用户名" rules={[{ required: true, message: '请输入用户名' }]} />
          <ProFormText.Password
            name="password"
            label="初始密码"
            placeholder="至少 8 位"
            rules={[{ required: true, message: '请输入初始密码' }]}
          />
          <ProFormText name="displayName" label="显示名" rules={[{ required: true, message: '请输入显示名' }]} />
          <ProFormSelect
            name="role"
            label="角色"
            options={[
              { value: 'MEMBER', label: 'MEMBER' },
              { value: 'ADMIN', label: 'ADMIN' },
            ]}
            rules={[{ required: true, message: '请选择角色' }]}
          />
        </ModalForm>
      }
    >
      <BulkActionBar count={selectedIds.length} onClear={() => setSelectedIds([])}>
        <Popconfirm title={`确认移除选中的 ${selectedIds.length} 个成员？`} onConfirm={() => void removeSelected()}>
          <Button size="small" danger>
            批量移除
          </Button>
        </Popconfirm>
      </BulkActionBar>
      <PagedTable<MemberView>
        rowKey="id"
        columns={memberColumns}
        search={false}
        options={false}
        rowSelection={{
          selectedRowKeys: selectedIds,
          onChange: (keys) => setSelectedIds(keys.map(Number)),
        }}
        params={{ refreshToken, reload: reloadKey }}
        request={(params) => fetchPaged<MemberView>('/api/v1/members', params, [], (msg) => message.error(msg))}
        scroll={{ x: 760 }}
      />
    </ListPanel>
  );
}
