"use client";

/**
 * AI 配置组管理：多组配置卡片 + 启用/试连通/编辑/删除。
 */
import { useCallback, useEffect, useState } from "react";
import { asArray, asRecord, del, get, post, put } from "@/lib/api";
import { showToast } from "../components/Toast";

const MODEL_FIELDS = [
  ["chat", "chatModel", "对话模型"],
  ["answer", "answerModel", "实时参考回答模型"],
  ["judge", "judgeModel", "问题判定模型"],
  ["asr", "asrModel", "语音识别模型"],
  ["embedding", "embeddingModel", "向量模型"],
] as const;

type ModelRole = (typeof MODEL_FIELDS)[number][0];
type PlatformView = { baseUrl: string; apiKeyMasked: string };
type PlatformForm = PlatformView & { apiKey: string };

interface AiGroup {
  id: string;
  name: string;
  baseUrl: string;
  chatModel: string;
  answerModel: string;
  judgeModel: string;
  asrModel: string;
  embeddingModel: string;
  embedDim: number;
  enabled: boolean;
  apiKeyMasked: string;
  remark: string;
  platforms: Partial<Record<ModelRole, PlatformView>>;
}

interface GroupForm {
  name: string;
  baseUrl: string;
  apiKey: string;
  chatModel: string;
  answerModel: string;
  judgeModel: string;
  asrModel: string;
  embeddingModel: string;
  embedDim: string;
  remark: string;
  platforms: Partial<Record<ModelRole, PlatformForm>>;
}

const EMPTY_FORM: GroupForm = {
  name: "", baseUrl: "", apiKey: "", chatModel: "", answerModel: "",
  judgeModel: "", asrModel: "", embeddingModel: "", embedDim: "1536", remark: "", platforms: {},
};

function normalize(raw: unknown): AiGroup[] {
  return asArray(asRecord(raw).items ?? raw).map((item) => ({
    id: String(item.id ?? ""),
    name: String(item.name ?? ""),
    baseUrl: String(item.baseUrl ?? item.base_url ?? ""),
    chatModel: String(item.chatModel ?? item.chat_model ?? ""),
    answerModel: String(item.answerModel ?? item.answer_model ?? ""),
    judgeModel: String(item.judgeModel ?? item.judge_model ?? ""),
    asrModel: String(item.asrModel ?? item.asr_model ?? ""),
    embeddingModel: String(item.embeddingModel ?? item.embedding_model ?? ""),
    embedDim: Number(item.embedDim ?? item.embed_dim ?? 1536) || 1536,
    enabled: Boolean(item.enabled),
    apiKeyMasked: String(item.apiKeyMasked ?? item.api_key_masked ?? ""),
    remark: String(item.remark ?? ""),
    platforms: Object.fromEntries(MODEL_FIELDS.flatMap(([role]) => {
      const platform = asRecord(asRecord(item.platforms)[role]);
      return typeof platform.baseUrl === "string" ? [[role, {
        baseUrl: platform.baseUrl, apiKeyMasked: String(platform.apiKeyMasked ?? ""),
      }]] : [];
    })),
  }));
}

export default function AiConfigGroupsSection() {
  const [groups, setGroups] = useState<AiGroup[]>([]);
  const [editingId, setEditingId] = useState<string | null>(null); // null=列表态，"new"=新建
  const [form, setForm] = useState<GroupForm>(EMPTY_FORM);
  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState<string | null>(null);

  const reload = useCallback(() => {
    get<unknown>("/ai/config-groups")
      .then((raw) => setGroups(normalize(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(reload, [reload]);

  function startCreate() {
    setForm(EMPTY_FORM);
    setEditingId("new");
  }

  function startEdit(group: AiGroup) {
    setForm({
      name: group.name, baseUrl: group.baseUrl, apiKey: "",
      chatModel: group.chatModel, answerModel: group.answerModel,
      judgeModel: group.judgeModel, asrModel: group.asrModel,
      embeddingModel: group.embeddingModel, embedDim: String(group.embedDim),
      remark: group.remark,
      platforms: Object.fromEntries(Object.entries(group.platforms).map(([role, platform]) =>
        [role, { ...platform, apiKey: "" }],
      )),
    });
    setEditingId(group.id);
  }

  async function save() {
    setSaving(true);
    try {
      const payload = {
        name: form.name,
        baseUrl: form.baseUrl,
        apiKey: form.apiKey || undefined, // 留空表示不修改密钥
        chatModel: form.chatModel, answerModel: form.answerModel,
        judgeModel: form.judgeModel, asrModel: form.asrModel,
        embeddingModel: form.embeddingModel,
        embedDim: Number(form.embedDim) || 1536,
        remark: form.remark,
        platforms: Object.fromEntries(Object.entries(form.platforms).map(([role, platform]) =>
          [role, { baseUrl: platform.baseUrl, apiKey: platform.apiKey || undefined }],
        )),
      };
      if (editingId === "new") {
        await post("/ai/config-groups", payload);
        showToast("配置组已创建");
      } else if (editingId) {
        await put(`/ai/config-groups/${editingId}`, payload);
        showToast("配置组已保存，60 秒内全局生效");
      }
      setEditingId(null);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setSaving(false);
    }
  }

  async function enable(group: AiGroup) {
    try {
      await post(`/ai/config-groups/${group.id}/enable`, {});
      showToast(`已启用「${group.name}」`);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function remove(group: AiGroup) {
    if (!window.confirm(`确定删除配置组「${group.name}」？`)) return;
    try {
      await del(`/ai/config-groups/${group.id}`);
      showToast("已删除");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function test(group: AiGroup) {
    setTesting(group.id);
    try {
      const raw = await post<unknown>(`/ai/config-groups/${group.id}/test`, {});
      const body = asRecord(raw);
      if (body.ok) {
        showToast(`连通成功，耗时 ${body.latencyMs}ms`);
      } else {
        showToast(`连通失败：${body.error || "未知错误"}`, true);
      }
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setTesting(null);
    }
  }

  if (editingId !== null) {
    return (
      <>
        <div className="section-title">{editingId === "new" ? "新建 AI 配置组" : "编辑 AI 配置组"}</div>
        <div className="card" style={{ marginTop: 12 }}>
          <div className="form-grid">
            {([
              ["name", "配置组名称（如：生产-DeepSeek）"],
              ["baseUrl", "共享平台 Base URL"],
              ["apiKey", "共享平台 API Key（编辑时留空表示不修改）"],
              ["embedDim", "向量维度"],
              ["remark", "备注"],
            ] as const).map(([key, label]) => (
              <div key={key}>
                <label>{label}</label>
                <input
                  type={key === "apiKey" ? "password" : "text"}
                  value={form[key]}
                  autoComplete="off"
                  onChange={(e) => setForm({ ...form, [key]: e.target.value })}
                />
              </div>
            ))}
          </div>
          <div className="form-grid" style={{ marginTop: 16 }}>
            {MODEL_FIELDS.map(([role, field, label]) => {
              const platform = form.platforms[role];
              return (
                <fieldset key={role} className="card">
                  <legend>{label}</legend>
                  <label htmlFor={`${role}-model`}>模型名称</label>
                  <input id={`${role}-model`} value={form[field]}
                    onChange={(e) => setForm({ ...form, [field]: e.target.value })} />
                  <label htmlFor={`${role}-platform`}>平台来源</label>
                  <select id={`${role}-platform`} value={platform ? "custom" : "shared"}
                    onChange={(e) => {
                      const platforms = { ...form.platforms };
                      if (e.target.value === "custom") {
                        platforms[role] = { baseUrl: "", apiKey: "", apiKeyMasked: "" };
                      } else {
                        delete platforms[role];
                      }
                      setForm({ ...form, platforms });
                    }}>
                    <option value="shared">使用共享平台</option>
                    <option value="custom">使用独立平台</option>
                  </select>
                  {platform && <>
                    <label htmlFor={`${role}-url`}>独立平台 Base URL</label>
                    <input id={`${role}-url`} type="url" value={platform.baseUrl}
                      onChange={(e) => setForm({ ...form, platforms: {
                        ...form.platforms, [role]: { ...platform, baseUrl: e.target.value },
                      } })} />
                    <label htmlFor={`${role}-key`}>独立平台 API Key</label>
                    <input id={`${role}-key`} type="password" autoComplete="off" value={platform.apiKey}
                      placeholder={platform.apiKeyMasked ? `已保存 ${platform.apiKeyMasked}，留空保留` : undefined}
                      onChange={(e) => setForm({ ...form, platforms: {
                        ...form.platforms, [role]: { ...platform, apiKey: e.target.value },
                      } })} />
                  </>}
                </fieldset>
              );
            })}
          </div>
          <div style={{ marginTop: 12, display: "flex", gap: 8 }}>
            <button className="btn-sm" disabled={saving} onClick={save}>{saving ? "保存中…" : "保存"}</button>
            <button className="btn-sm" onClick={() => setEditingId(null)}>取消</button>
          </div>
        </div>
      </>
    );
  }

  return (
    <>
      <div className="section-title" style={{ display: "flex", justifyContent: "space-between" }}>
        <span>AI 配置组</span>
        <button className="btn-sm" onClick={startCreate}>+ 新建配置组</button>
      </div>
      <div className="hint" style={{ marginTop: 4 }}>
        启用其中一组即全平台生效（60 秒内热切换）；向量维度变更需与 Qdrant 集合维度一致（默认 1536）。
      </div>
      {groups.map((group) => (
        <div key={group.id} className="card" style={{ marginTop: 12 }}>
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
            <strong>{group.name}</strong>
            <span className={`badge ${group.enabled ? "green" : ""}`}>{group.enabled ? "已启用" : "未启用"}</span>
          </div>
          <div className="hint" style={{ marginTop: 6 }}>
            共享平台 {group.baseUrl || "默认 Base URL"} · Key {group.apiKeyMasked || "未配置"}
            {group.remark && <> · {group.remark}</>}
          </div>
          <ul className="hint">
            {MODEL_FIELDS.map(([role, field, label]) => (
              <li key={role}>{label} {group[field]} · {group.platforms[role]?.baseUrl || "共享平台"}
                {role === "embedding" && ` · ${group.embedDim} 维`}
              </li>
            ))}
          </ul>
          <div style={{ marginTop: 10, display: "flex", gap: 8, flexWrap: "wrap" }}>
            {!group.enabled && <button className="btn-sm" onClick={() => enable(group)}>启用</button>}
            <button className="btn-sm" disabled={testing === group.id} onClick={() => test(group)}>
              {testing === group.id ? "测试中…" : "测试对话模型"}
            </button>
            <button className="btn-sm" onClick={() => startEdit(group)}>编辑</button>
            {!group.enabled && <button className="btn-sm" onClick={() => remove(group)}>删除</button>}
          </div>
        </div>
      ))}
      {groups.length === 0 && <div className="hint" style={{ marginTop: 12 }}>暂无配置组，点击右上角新建</div>}
    </>
  );
}
