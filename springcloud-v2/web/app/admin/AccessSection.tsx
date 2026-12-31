"use client";

import { useEffect, useMemo, useState, type FormEvent } from "react";
import { del, get, post, put } from "@/lib/api";
import { showToast } from "../components/Toast";
import styles from "./access.module.css";

const BASE = "/admin/rbac";
const PAGE_SIZE = 20;
type Mode = "roles" | "members" | "audit";
type Permission = { code: string; group: string; label: string; assignable: boolean };
type Role = { code: string; name: string; description: string; system: boolean; permissions: string[]; memberCount: number };
type Member = { id: string; email: string; nickname: string; active: boolean; superAdmin: boolean; roles: string[] };
type Audit = { id: number; actorId: string; action: string; target: string; before: string; after: string; createdAt: string };
type Slice<T> = { items: T[]; total: number };
const MODES: { id: Mode; label: string }[] = [{ id: "roles", label: "角色" }, { id: "members", label: "成员授权" }, { id: "audit", label: "变更记录" }];
const ACTIONS: Record<string, string> = { ROLE_CREATED: "新建角色", ROLE_UPDATED: "修改角色", ROLE_DELETED: "删除角色", MEMBER_ROLES_CHANGED: "调整成员角色" };
const emptyRole = (): Role => ({ code: "", name: "", description: "", permissions: [], memberCount: 0, system: false });

export default function AccessSection() {
  const [mode, setMode] = useState<Mode>("roles");
  const [revision, setRevision] = useState(0);
  const [roles, setRoles] = useState<Role[]>([]);
  const [catalog, setCatalog] = useState<Permission[]>([]);
  const [members, setMembers] = useState<Slice<Member>>({ items: [], total: 0 });
  const [audit, setAudit] = useState<Slice<Audit>>({ items: [], total: 0 });
  const [page, setPage] = useState(0);
  const [filtered, setFiltered] = useState("");
  const [keyword, setKeyword] = useState("");
  const [editor, setEditor] = useState<{ role: Role; create: boolean } | null>(null);
  const [member, setMember] = useState<Member | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [saveError, setSaveError] = useState("");

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError("");
    const data = mode === "roles"
      ? Promise.all([get<Role[]>(`${BASE}/roles`), get<Permission[]>(`${BASE}/permissions`)]).then(([list, permissions]) => {
          if (active) { setRoles(list); setCatalog(permissions); }
        })
      : mode === "members"
        ? Promise.all([get<Role[]>(`${BASE}/roles`), get<Slice<Member>>(`${BASE}/members?page=${page}&size=${PAGE_SIZE}&keyword=${encodeURIComponent(filtered)}`)]).then(([list, result]) => {
            if (active) { setRoles(list); setMembers(result); }
          })
        : get<Slice<Audit>>(`${BASE}/audit?page=${page}&size=${PAGE_SIZE}`).then((result) => { if (active) setAudit(result); });
    data.catch((e: Error) => { if (active) setError(e.message); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [mode, revision, page, filtered]);

  const grouped = useMemo(() => catalog.reduce<Record<string, Permission[]>>((groups, item) => {
    (groups[item.group] ??= []).push(item);
    return groups;
  }, {}), [catalog]);
  const roleName = (code: string) => roles.find((role) => role.code === code)?.name ?? code;
  const reload = () => setRevision((value) => value + 1);
  const openMode = (next: Mode) => { setMode(next); setPage(0); setEditor(null); setMember(null); setSaveError(""); };
  const toggle = (codes: string[], code: string) => codes.includes(code) ? codes.filter((item) => item !== code) : [...codes, code];
  const total = mode === "audit" ? audit.total : members.total;

  async function mutate(action: () => Promise<unknown>, message: string) {
    setSaving(true);
    setSaveError("");
    try {
      await action();
      setEditor(null);
      setMember(null);
      reload();
      showToast(message);
    } catch (e) { setSaveError((e as Error).message); }
    finally { setSaving(false); }
  }

  function saveRole(event: FormEvent) {
    event.preventDefault();
    if (!editor) return;
    const { role, create } = editor;
    const path = `${BASE}/roles/${encodeURIComponent(role.code)}`;
    const body = { name: role.name.trim(), description: role.description.trim(), permissions: role.permissions };
    void mutate(() => create ? post(path, body) : put(path, body), create ? "角色已创建" : "角色已更新");
  }

  function saveMember(event: FormEvent) {
    event.preventDefault();
    if (!member) return;
    void mutate(() => put(`${BASE}/members/${encodeURIComponent(member.id)}`, { roles: member.roles }), "成员角色已更新");
  }

  return <div className={styles.stack}>
    <div className={styles.toolbar} role="group" aria-label="角色权限管理视图">
      {MODES.map((item) => <button type="button" key={item.id} className={mode === item.id ? "" : "ghost"} aria-pressed={mode === item.id} disabled={saving} onClick={() => openMode(item.id)}>{item.label}</button>)}
    </div>
    {mode === "members" && <form className={styles.toolbar} onSubmit={(event) => { event.preventDefault(); setPage(0); setFiltered(keyword.trim()); reload(); }}>
      <label htmlFor="rbac-member-search">查找账号</label>
      <input id="rbac-member-search" value={keyword} onChange={(event) => setKeyword(event.target.value)} placeholder="邮箱或昵称" maxLength={160} />
      <button type="submit" className="ghost" disabled={saving}>搜索</button>
    </form>}
    {loading && <p role="status" className="hint">正在加载…</p>}
    {error && <div className="card" role="alert"><p>{error}</p><button className="ghost" onClick={reload}>重试</button></div>}
    {!!saveError && !editor && !member && <p role="alert">{saveError}</p>}

    {mode === "roles" && !loading && !error && <>
      <div className={styles.toolbar}><p className="hint">管理权限包含同模块的查看权限。角色可授予多个账号。</p><button type="button" disabled={saving} onClick={() => { setEditor({ role: emptyRole(), create: true }); setSaveError(""); }}>新建角色</button></div>
      {editor && <form className="card" onSubmit={saveRole} aria-label={editor.create ? "新建角色" : "编辑角色"}>
        <h2>{editor.create ? "新建角色" : `编辑角色 · ${editor.role.name}`}</h2>
        <fieldset className={styles.form} disabled={saving}>
          <div className="form-grid">
            <label>角色编码<input autoFocus={editor.create} value={editor.role.code} readOnly={!editor.create} required pattern="[A-Z][A-Z0-9_]{1,39}" title="2–40 位大写字母、数字或下划线，以字母开头" onChange={(event) => setEditor({ ...editor, role: { ...editor.role, code: event.target.value.toUpperCase() } })} /></label>
            <label>角色名称<input autoFocus={!editor.create} value={editor.role.name} required maxLength={80} onChange={(event) => setEditor({ ...editor, role: { ...editor.role, name: event.target.value } })} /></label>
            <label className="full">描述<input value={editor.role.description} maxLength={300} onChange={(event) => setEditor({ ...editor, role: { ...editor.role, description: event.target.value } })} /></label>
          </div>
          <div className={styles.permissions}>
            {Object.entries(grouped).map(([group, items]) => <fieldset key={group} className={styles.permissionGroup}><legend>{group}</legend>
              {items.map((item) => <label key={item.code} className={styles.check}>
                <input type="checkbox" disabled={!item.assignable} checked={editor.role.permissions.includes(item.code)} onChange={() => setEditor({ ...editor, role: { ...editor.role, permissions: toggle(editor.role.permissions, item.code) } })} />
                <span>{item.label}{!item.assignable && item.code !== "rbac.manage" && <small>仅超级管理员</small>}</span>
              </label>)}
            </fieldset>)}
          </div>
          {saveError && <p role="alert">{saveError}</p>}
          <div className={styles.toolbar}><button type="submit">保存角色</button><button type="button" className="ghost" onClick={() => { setEditor(null); setSaveError(""); }}>取消</button></div>
        </fieldset>
        {saving && <p className="hint" role="status">正在保存…</p>}
      </form>}
      <div className={styles.grid}>{roles.map((role) => <article key={role.code} className={`card ${styles.role}`}>
        <div className={styles.toolbar}><h2>{role.name}</h2><span className="badge">{role.system ? "系统角色" : `${role.memberCount} 人已分配`}</span></div>
        <code>{role.code}</code><p className="hint">{role.description || "未填写描述"}</p>
        <div className={styles.tags}>{role.system ? <span className="badge">全部权限</span> : role.permissions.length ? role.permissions.map((code) => <span className="badge" key={code}>{catalog.find((item) => item.code === code)?.label ?? code}</span>) : <span className="hint">未授予权限</span>}</div>
        {!role.system && <div className={styles.toolbar}>
          <button type="button" className="ghost" disabled={saving} onClick={() => { setEditor({ role, create: false }); setSaveError(""); }}>编辑</button>
          <button type="button" className="ghost" disabled={saving || role.memberCount > 0} title={role.memberCount ? "先解除成员授权" : "删除角色"} onClick={() => {
            if (window.confirm(`确定删除「${role.name}」？`)) void mutate(() => del(`${BASE}/roles/${encodeURIComponent(role.code)}`), "角色已删除");
          }}>删除</button>
        </div>}
      </article>)}</div>
    </>}

    {mode === "members" && !error && <>
      {member && <form className="card" onSubmit={saveMember} aria-label="编辑成员角色">
        <h2>分配角色 · {member.email}</h2>
        <p className="hint">多个角色的权限会合并；取消全部勾选即可撤销后台授权。</p>
        <fieldset className={styles.form} disabled={saving}>
          <legend className="hint">{member.active ? "可分配角色" : "停用账号只能清空角色"}</legend>
          {roles.filter((role) => !role.system).map((role) => <label key={role.code} className={styles.check}>
            <input autoFocus={role.code === roles.find((item) => !item.system)?.code && member.active} type="checkbox" disabled={!member.active} checked={member.roles.includes(role.code)} onChange={() => setMember({ ...member, roles: toggle(member.roles, role.code) })} />
            <span>{role.name}<small>{role.description || role.code}</small></span>
          </label>)}
          {!member.active && <button type="button" className="ghost" disabled={!member.roles.length} onClick={() => setMember({ ...member, roles: [] })}>清空已分配角色</button>}
          {saveError && <p role="alert">{saveError}</p>}
          <div className={styles.toolbar}><button type="submit" disabled={!member.active && member.roles.length > 0}>保存授权</button><button type="button" className="ghost" onClick={() => { setMember(null); setSaveError(""); }}>取消</button></div>
        </fieldset>
        {saving && <p role="status" className="hint">正在保存…</p>}
      </form>}
      {!loading && <div className={`card ${styles.table}`} tabIndex={0} role="region" aria-label="成员列表">
        <table className="table"><thead><tr><th scope="col">账号</th><th scope="col">状态</th><th scope="col">角色</th><th scope="col">操作</th></tr></thead>
          <tbody>{members.items.map((row) => <tr key={row.id}>
            <td>{row.email}<small className={styles.secondary}>{row.nickname}</small></td><td>{row.active ? "正常" : "已停用"}</td>
            <td><div className={styles.tags}>{row.roles.length ? row.roles.map((code) => <span key={code} className="badge">{roleName(code)}</span>) : "未分配"}</div></td>
            <td>{row.superAdmin ? <span className="hint">系统角色不可修改</span> : <button type="button" className="ghost" disabled={saving} onClick={() => { setMember(row); setSaveError(""); }}>分配角色</button>}</td>
          </tr>)}</tbody></table>
        {!members.items.length && <p className="hint">没有匹配的账号。</p>}
      </div>}
    </>}

    {mode === "audit" && !loading && !error && <div className={`card ${styles.table}`} tabIndex={0} role="region" aria-label="授权变更记录">
      <table className="table"><thead><tr><th scope="col">时间</th><th scope="col">操作</th><th scope="col">操作账号 ID</th><th scope="col">目标</th><th scope="col">详情</th></tr></thead>
        <tbody>{audit.items.map((item) => <tr key={item.id}>
          <td><time dateTime={item.createdAt}>{new Date(item.createdAt).toLocaleString("zh-CN", { hour12: false })}</time></td><td>{ACTIONS[item.action] ?? item.action}</td><td><code>{item.actorId}</code></td><td><code>{item.target}</code></td>
          <td><details><summary>查看变更</summary><dl className={styles.audit}><dt>变更前</dt><dd>{item.before}</dd><dt>变更后</dt><dd>{item.after}</dd></dl></details></td>
        </tr>)}</tbody></table>
      {!audit.items.length && <p className="hint">还没有角色或授权变更。</p>}
    </div>}
    {mode !== "roles" && !loading && !error && total > PAGE_SIZE && <div className={styles.toolbar} aria-label="分页">
      <button type="button" className="ghost" disabled={page === 0 || saving} onClick={() => setPage((value) => value - 1)}>上一页</button>
      <span className="hint">第 {page + 1} / {Math.ceil(total / PAGE_SIZE)} 页</span>
      <button type="button" className="ghost" disabled={(page + 1) * PAGE_SIZE >= total || saving} onClick={() => setPage((value) => value + 1)}>下一页</button>
    </div>}
  </div>;
}
