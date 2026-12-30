"use client";

/**
 * 智能体工具管理：内置工具启停/描述覆盖 + 自定义 HTTP/Webhook 工具 CRUD 与连通测试。
 * 所有改动由后端主动失效缓存，下一条对话立即生效。
 */
import { useCallback, useEffect, useState } from "react";
import { asArray, asRecord, del, get, post, put } from "@/lib/api";
import { showToast } from "../components/Toast";

interface ToolItem {
  id: string;
  name: string;
  scope: string;
  description: string;
  parametersSchema: string;
  enabled: boolean;
  builtin: boolean;
  highRisk: boolean;
  httpMethod: string;
  url: string;
  bodyTemplate: string;
  timeoutMs: number;
  remark: string;
  headersMasked: string;
  updatedAt: string;
}

interface ToolForm {
  id: string;
  name: string;
  scope: string;
  description: string;
  parametersSchema: string;
  httpMethod: string;
  url: string;
  headersJson: string;
  bodyTemplate: string;
  timeoutMs: number;
  enabled: boolean;
  highRisk: boolean;
  remark: string;
}

const EMPTY_FORM: ToolForm = {
  id: "",
  name: "",
  scope: "ASSISTANT",
  description: "",
  parametersSchema: '{"type":"object","properties":{}}',
  httpMethod: "POST",
  url: "",
  headersJson: "",
  bodyTemplate: "",
  timeoutMs: 5000,
  enabled: true,
  highRisk: false,
  remark: "",
};

const SCOPE_LABEL: Record<string, string> = {
  ASSISTANT: "全局 AI 助手",
  PREPARATION: "面试准备助手",
  BOTH: "两个助手",
};

function normalize(raw: unknown): ToolItem[] {
  return asArray(asRecord(raw).items ?? raw).map((item) => ({
    id: String(item.id ?? ""),
    name: String(item.name ?? ""),
    scope: String(item.scope ?? "ASSISTANT"),
    description: String(item.description ?? ""),
    parametersSchema: String(item.parametersSchema ?? "{}"),
    enabled: Boolean(item.enabled),
    builtin: Boolean(item.builtin),
    highRisk: Boolean(item.highRisk),
    httpMethod: String(item.httpMethod ?? ""),
    url: String(item.url ?? ""),
    bodyTemplate: String(item.bodyTemplate ?? ""),
    timeoutMs: Number(item.timeoutMs ?? 0) || 0,
    remark: String(item.remark ?? ""),
    headersMasked: String(item.headersMasked ?? ""),
    updatedAt: String(item.updatedAt ?? ""),
  }));
}

export default function AgentToolsSection() {
  const [rows, setRows] = useState<ToolItem[]>([]);
  const [form, setForm] = useState<ToolForm | null>(null);
  const [editingDesc, setEditingDesc] = useState<string | null>(null);
  const [descDraft, setDescDraft] = useState("");
  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState<string | null>(null);

  const reload = useCallback(() => {
    get<unknown>("/ai/tools")
      .then((raw) => setRows(normalize(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(reload, [reload]);

  const builtins = rows.filter((r) => r.builtin);
  const customs = rows.filter((r) => !r.builtin);

  async function toggleBuiltin(tool: ToolItem) {
    try {
      await put(`/ai/tools/builtin/${encodeURIComponent(tool.name)}/enabled`, { enabled: !tool.enabled });
      showToast(tool.enabled ? `已停用「${tool.name}」，下一条对话生效` : `已启用「${tool.name}」，下一条对话生效`);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  function startEditDesc(tool: ToolItem) {
    setEditingDesc(tool.name);
    setDescDraft(tool.description);
  }

  async function saveDesc() {
    if (!editingDesc) return;
    try {
      await put(`/ai/tools/builtin/${encodeURIComponent(editingDesc)}/description`, { description: descDraft });
      showToast("工具描述已更新，下一条对话生效");
      setEditingDesc(null);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  function startCreate() {
    setForm({ ...EMPTY_FORM });
  }

  function startEdit(tool: ToolItem) {
    setForm({
      id: tool.id,
      name: tool.name,
      scope: tool.scope,
      description: tool.description,
      parametersSchema: tool.parametersSchema,
      httpMethod: tool.httpMethod || "POST",
      url: tool.url,
      headersJson: "",
      bodyTemplate: tool.bodyTemplate,
      timeoutMs: tool.timeoutMs || 5000,
      enabled: tool.enabled,
      highRisk: tool.highRisk,
      remark: tool.remark,
    });
  }

  async function saveCustom() {
    if (!form) return;
    setSaving(true);
    try {
      const payload = {
        name: form.name,
        scope: form.scope,
        description: form.description,
        parametersSchema: form.parametersSchema,
        httpMethod: form.httpMethod,
        url: form.url,
        headersJson: form.headersJson || undefined,
        bodyTemplate: form.bodyTemplate || undefined,
        timeoutMs: Number(form.timeoutMs) || 5000,
        enabled: form.enabled,
        highRisk: form.highRisk,
        remark: form.remark,
      };
      if (form.id) {
        await put(`/ai/tools/custom/${encodeURIComponent(form.id)}`, payload);
        showToast("自定义工具已保存，下一条对话生效");
      } else {
        await post("/ai/tools/custom", payload);
        showToast("自定义工具已创建，下一条对话生效");
      }
      setForm(null);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setSaving(false);
    }
  }

  async function toggleCustom(tool: ToolItem) {
    try {
      await put(`/ai/tools/custom/${encodeURIComponent(tool.id)}/enabled`, { enabled: !tool.enabled });
      showToast(tool.enabled ? "已停用" : "已启用");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function removeCustom(tool: ToolItem) {
    if (!window.confirm(`确定删除自定义工具「${tool.name}」？`)) return;
    try {
      await del(`/ai/tools/custom/${encodeURIComponent(tool.id)}`);
      showToast("已删除");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function testCustom(tool: ToolItem) {
    setTesting(tool.id);
    try {
      const raw = await post<unknown>(`/ai/tools/custom/${encodeURIComponent(tool.id)}/test`, {});
      const body = asRecord(raw);
      if (body.ok) {
        showToast(`调用成功（HTTP ${body.status}，${body.latencyMs}ms）`);
      } else {
        showToast(`调用失败：${body.error || `HTTP ${body.status ?? "—"}`}`, true);
      }
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setTesting(null);
    }
  }

  if (form) {
    return (
      <>
        <div className="section-title">{form.id ? "编辑自定义工具" : "新建自定义工具"}</div>
        <div className="card" style={{ marginTop: 12 }}>
          <div className="form-grid">
            <div>
              <label>工具名 *（小写字母开头，仅字母数字下划线）</label>
              <input
                value={form.name}
                disabled={Boolean(form.id)}
                onChange={(e) => setForm({ ...form, name: e.target.value })}
                placeholder="如 get_company_news"
              />
            </div>
            <div>
              <label>适用范围 *</label>
              <select value={form.scope} onChange={(e) => setForm({ ...form, scope: e.target.value })}>
                <option value="ASSISTANT">全局 AI 助手</option>
                <option value="PREPARATION">面试准备助手</option>
                <option value="BOTH">两个助手</option>
              </select>
            </div>
            <div>
              <label>HTTP 方法 *</label>
              <select value={form.httpMethod} onChange={(e) => setForm({ ...form, httpMethod: e.target.value })}>
                <option>GET</option><option>POST</option><option>PUT</option><option>PATCH</option><option>DELETE</option>
              </select>
            </div>
            <div>
              <label>超时（毫秒，1000~30000）</label>
              <input
                type="number"
                value={form.timeoutMs}
                onChange={(e) => setForm({ ...form, timeoutMs: Number(e.target.value) || 5000 })}
              />
            </div>
            <div className="full">
              <label>工具描述 *（供模型判断何时调用）</label>
              <input
                value={form.description}
                onChange={(e) => setForm({ ...form, description: e.target.value })}
                placeholder="如：查询指定公司的最新面试经验与岗位动态"
              />
            </div>
            <div className="full">
              <label>目标 URL *（支持 {'{参数名}'} 占位符）</label>
              <input
                value={form.url}
                onChange={(e) => setForm({ ...form, url: e.target.value })}
                placeholder="如：http://localhost:8085/internal/tools/news?company={name}"
              />
            </div>
            <div className="full">
              <label>参数 JSON Schema *（type=object，供模型生成参数）</label>
              <textarea
                rows={6}
                value={form.parametersSchema}
                onChange={(e) => setForm({ ...form, parametersSchema: e.target.value })}
              />
            </div>
            <div className="full">
              <label>请求头 JSON（可选，加密存储，可放鉴权 Token）</label>
              <textarea
                rows={3}
                value={form.headersJson}
                autoComplete="off"
                placeholder={'{"Authorization":"Bearer xxx"}'}
                onChange={(e) => setForm({ ...form, headersJson: e.target.value })}
              />
            </div>
            <div className="full">
              <label>请求体模板（可选，JSON 对象，支持 {'{参数名}'} 占位符；留空则直接发送参数 JSON）</label>
              <textarea
                rows={4}
                value={form.bodyTemplate}
                placeholder={'{"companyName":"{name}"}'}
                onChange={(e) => setForm({ ...form, bodyTemplate: e.target.value })}
              />
            </div>
            <div className="full">
              <label>备注</label>
              <input value={form.remark} onChange={(e) => setForm({ ...form, remark: e.target.value })} />
            </div>
          </div>
          <div style={{ display: "flex", gap: 14, marginTop: 12, flexWrap: "wrap" }}>
            <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
              <input type="checkbox" checked={form.enabled} onChange={(e) => setForm({ ...form, enabled: e.target.checked })} />
              启用
            </label>
            <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
              <input type="checkbox" checked={form.highRisk} onChange={(e) => setForm({ ...form, highRisk: e.target.checked })} />
              高危操作（需用户在确认卡片上确认后执行）
            </label>
          </div>
          <p className="hint" style={{ marginTop: 10 }}>
            调用时自动注入 X-AI-User-Id / X-AI-Session-Id 请求头，仅配置可信的内网或服务地址；响应截断至 2000 字回填模型。
          </p>
          <div style={{ marginTop: 12, display: "flex", gap: 8 }}>
            <button className="btn-sm" disabled={saving} onClick={saveCustom}>{saving ? "保存中…" : "保存"}</button>
            <button className="btn-sm" onClick={() => setForm(null)}>取消</button>
          </div>
        </div>
      </>
    );
  }

  return (
    <>
      <div className="section-title" style={{ display: "flex", justifyContent: "space-between" }}>
        <span>智能体工具配置</span>
        <button className="btn-sm" onClick={startCreate}>+ 新建自定义工具</button>
      </div>
      <p className="hint" style={{ margin: "4px 0 12px" }}>
        内置工具可启停与覆盖描述；自定义工具通过 HTTP/Webhook 由服务端代理执行。后台保存后主动刷新缓存，下一条对话立即按新配置生效。
      </p>

      <div className="section-title">内置工具（{builtins.length}）</div>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>工具名</th><th>适用范围</th><th>描述</th><th>状态</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {builtins.map((tool) => (
              <tr key={tool.name}>
                <td className="wrap">
                  <b>{tool.name}</b>
                  {tool.highRisk && <span className="badge" style={{ marginLeft: 6 }}>高危</span>}
                </td>
                <td>{SCOPE_LABEL[tool.scope] ?? tool.scope}</td>
                <td className="wrap" style={{ maxWidth: 420 }}>
                  {editingDesc === tool.name ? (
                    <input value={descDraft} onChange={(e) => setDescDraft(e.target.value)} />
                  ) : (
                    tool.description
                  )}
                </td>
                <td><span className={`badge ${tool.enabled ? "green" : "amber"}`}>{tool.enabled ? "启用" : "停用"}</span></td>
                <td>
                  <div className="ops">
                    {editingDesc === tool.name ? (
                      <>
                        <button className="btn-sm" onClick={saveDesc}>保存</button>
                        <button className="ghost btn-sm" onClick={() => setEditingDesc(null)}>取消</button>
                      </>
                    ) : (
                      <>
                        <button className="ghost btn-sm" onClick={() => startEditDesc(tool)}>改描述</button>
                        <button className={`${tool.enabled ? "danger" : "ghost"} btn-sm`} onClick={() => toggleBuiltin(tool)}>
                          {tool.enabled ? "停用" : "启用"}
                        </button>
                      </>
                    )}
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="section-title" style={{ marginTop: 20 }}>自定义 HTTP/Webhook 工具（{customs.length}）</div>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>工具名</th><th>范围</th><th>请求</th><th>状态</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {customs.length === 0 && (
              <tr><td colSpan={5} className="hint" style={{ textAlign: "center" }}>暂无自定义工具</td></tr>
            )}
            {customs.map((tool) => (
              <tr key={tool.name}>
                <td className="wrap">
                  <b>{tool.name}</b>
                  {tool.highRisk && <span className="badge" style={{ marginLeft: 6 }}>高危</span>}
                  <div className="hint">{tool.description}</div>
                </td>
                <td>{SCOPE_LABEL[tool.scope] ?? tool.scope}</td>
                <td className="wrap" style={{ maxWidth: 360 }}>
                  <span className="badge">{tool.httpMethod}</span> {tool.url}
                  {tool.headersMasked && <div className="hint">Headers: {tool.headersMasked}</div>}
                </td>
                <td><span className={`badge ${tool.enabled ? "green" : "amber"}`}>{tool.enabled ? "启用" : "停用"}</span></td>
                <td>
                  <div className="ops">
                    <button className="ghost btn-sm" onClick={() => startEdit(tool)}>编辑</button>
                    <button className="ghost btn-sm" disabled={testing === tool.id} onClick={() => testCustom(tool)}>
                      {testing === tool.id ? "测试中…" : "测试"}
                    </button>
                    <button className={`${tool.enabled ? "danger" : "ghost"} btn-sm`} onClick={() => toggleCustom(tool)}>
                      {tool.enabled ? "停用" : "启用"}
                    </button>
                    <button className="danger btn-sm" onClick={() => removeCustom(tool)}>删除</button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}
