"use client";

/**
 * 管理端公共公司字典：维护全平台预置公司，用户端公司下拉自动展示，
 * 用户选用时自动复制为个人公司，不影响现有 user-scoped 申请逻辑。
 */
import { useCallback, useEffect, useState } from "react";
import { asArray, del, get, post } from "@/lib/api";
import { CompanyView, normalizeCompanies, isoTime } from "@/lib/career";
import { errText } from "@/lib/format";
import { showToast } from "../components/Toast";

const emptyForm = { name: "", industry: "", size: "", website: "", notes: "" };

function CompaniesSection({ canWrite }: { canWrite: boolean }) {
  const [rows, setRows] = useState<CompanyView[] | null>(null);
  const [form, setForm] = useState(emptyForm);
  const [busy, setBusy] = useState(false);

  const reload = useCallback(() => {
    get<unknown>("/admin/companies")
      .then((raw) => setRows(normalizeCompanies(raw)))
      .catch((e) => showToast(errText(e), true));
  }, []);

  useEffect(reload, [reload]);

  async function create() {
    if (!form.name.trim()) { showToast("公司名称必填", true); return; }
    setBusy(true);
    try {
      await post("/admin/companies", {
        name: form.name.trim(),
        industry: form.industry.trim() || undefined,
        size: form.size.trim() || undefined,
        website: form.website.trim() || undefined,
        notes: form.notes.trim() || undefined,
      });
      showToast("公共公司已添加，用户端可见");
      setForm(emptyForm);
      reload();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setBusy(false);
    }
  }

  async function remove(company: CompanyView) {
    if (!window.confirm(`确定删除公共公司「${company.name}」？已选用该公司的用户不受影响`)) return;
    try {
      await del(`/admin/companies/${company.id}`);
      showToast("公共公司已删除");
      reload();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  return (
    <>
      <div className="section-title">公共公司字典</div>
      <p className="hint" style={{ margin: "0 0 12px" }}>
        预置目标公司供全员在「求职管道 / 职位」页快速选用；用户也可自行填写公司名自动建档。
      </p>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>公司名称</th><th>行业</th><th>规模</th><th>官网</th><th>备注</th><th>创建时间</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows === null && <tr><td colSpan={7} className="hint" style={{ textAlign: "center" }}>正在加载…</td></tr>}
            {rows !== null && rows.length === 0 && (
              <tr><td colSpan={7} className="hint" style={{ textAlign: "center" }}>暂无公共公司{canWrite && "，可在下方添加"}</td></tr>
            )}
            {(rows ?? []).map((company) => (
              <tr key={company.id}>
                <td><b>{company.name}</b></td>
                <td>{company.industry || "—"}</td>
                <td>{company.size || "—"}</td>
                <td className="wrap">{company.website || "—"}</td>
                <td className="wrap">{company.notes || "—"}</td>
                <td className="hint">{isoTime(company.createdAt)}</td>
                <td>
                  {canWrite ? <button className="danger btn-sm" onClick={() => remove(company)}>删除</button> : <span className="hint">只读</span>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {canWrite && <div className="card" style={{ marginTop: 12, padding: 16 }}>
        <div className="section-title" style={{ marginTop: 0 }}>添加公共公司</div>
        <div className="form-grid">
          <div>
            <label>公司名称 *</label>
            <input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} placeholder="如：字节跳动" />
          </div>
          <div>
            <label>行业</label>
            <input value={form.industry} onChange={(e) => setForm({ ...form, industry: e.target.value })} placeholder="如：互联网" />
          </div>
          <div>
            <label>规模</label>
            <input value={form.size} onChange={(e) => setForm({ ...form, size: e.target.value })} placeholder="如：1000-5000 人" />
          </div>
          <div>
            <label>官网</label>
            <input value={form.website} onChange={(e) => setForm({ ...form, website: e.target.value })} placeholder="https://" />
          </div>
          <div className="full">
            <label>备注</label>
            <input value={form.notes} onChange={(e) => setForm({ ...form, notes: e.target.value })} placeholder="业务方向、常见岗位等" />
          </div>
        </div>
        <div style={{ marginTop: 12 }}>
          <button onClick={create} disabled={busy}>{busy ? "添加中…" : "添加公共公司"}</button>
        </div>
      </div>}
    </>
  );
}

export default CompaniesSection;
