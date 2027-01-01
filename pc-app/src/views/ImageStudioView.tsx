import { AlertCircle, CheckCircle2, Image, RefreshCw, Sparkles } from "lucide-react";
import { useEffect, useState } from "react";
import { maiApi } from "../api";
import type { ImageEngineStatus, ImageGenResult } from "../types";

export function ImageStudioView() {
  const [status, setStatus] = useState<ImageEngineStatus | null>(null);
  const [prompt, setPrompt] = useState("");
  const [negative, setNegative] = useState("blurry, low quality, watermark");
  const [steps, setSteps] = useState(20);
  const [size, setSize] = useState(512);
  const [enhance, setEnhance] = useState(true);
  const [copiedGuide, setCopiedGuide] = useState(false);
  const [generating, setGenerating] = useState(false);
  const [result, setResult] = useState<ImageGenResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  const probe = async () => {
    setError(null);
    try {
      const s = await maiApi.getImageEngineStatus();
      setStatus(s);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  useEffect(() => {
    probe().catch(() => {});
  }, []);

  const generate = async () => {
    if (!prompt.trim() || generating) return;
    setError(null);
    setResult(null);
    setGenerating(true);
    try {
      const finalPrompt = enhance
        ? `${prompt.trim()}, highly detailed, cinematic lighting, crisp focus, sharp composition`
        : prompt.trim();
      const res = await maiApi.generateImageLocal(finalPrompt, negative.trim(), size, size, steps);
      setResult(res);
      if (!res.ok) setError(res.message);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setGenerating(false);
    }
  };

  const copyLaunchCmd = async () => {
    try {
      await navigator.clipboard.writeText("webui-user.bat --api --listen");
      setCopiedGuide(true);
      setTimeout(() => setCopiedGuide(false), 1600);
    } catch {
      // Ignore clipboard failure
    }
  };

  return (
    <div className="view-scroll">
      {error && (
        <div className="banner error">
          <AlertCircle size={16} />
          <span>{error}</span>
        </div>
      )}
      {result?.ok && (
        <div className="banner ok">
          <CheckCircle2 size={16} />
          <span>{result.message} — saved in Files &amp; Share for Android preview/download.</span>
        </div>
      )}

      <div className="panel-card" style={{ marginBottom: 16 }}>
        <div className="panel-heading">
          <span>Local Zero-API-Key Image Engine</span>
          <button type="button" className="btn ghost" onClick={probe}>
            <RefreshCw size={13} />
            Detect
          </button>
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          <span className={`status-dot ${status?.online ? "online" : "offline"}`} />
          <strong style={{ fontSize: 13.5 }}>
            {status?.online ? `${status.backend} (${status.endpoint})` : "No local image engine detected"}
          </strong>
        </div>
        <p style={{ fontSize: 12.5, color: "var(--text-muted)" }}>
          {status?.message ??
            "Supports local Automatic1111/Forge (--api on 127.0.0.1:7860), ComfyUI (8188), and stable-diffusion.cpp (8080). Zero paid API keys."}
        </p>
        {!status?.online && (
          <div style={{ display: "flex", alignItems: "center", gap: 8, marginTop: 4 }}>
            <div className="mono-box" style={{ flex: 1 }}>webui-user.bat --api --listen</div>
            <button type="button" className="btn" onClick={copyLaunchCmd}>
              {copiedGuide ? "Copied!" : "Copy Flag"}
            </button>
          </div>
        )}
      </div>

      <div className="panel-card">
        <div className="panel-heading">
          <span>Image Studio</span>
          <Image size={14} />
        </div>
        <div className="field">
          <label htmlFor="img-prompt">Prompt</label>
          <textarea
            id="img-prompt"
            className="textarea"
            placeholder="e.g. futuristic cyan holographic HUD interface in dark studio lighting, minimal, sharp"
            value={prompt}
            onChange={(e) => setPrompt(e.target.value)}
          />
        </div>
        <div className="toggle-row">
          <div>
            <div style={{ fontWeight: 600, fontSize: 12.5 }}>Auto-Enhance Prompt</div>
            <div style={{ fontSize: 11, color: "var(--text-muted)" }}>Appends sharp lighting &amp; composition cues</div>
          </div>
          <button
            type="button"
            className={`switch ${enhance ? "on" : ""}`}
            onClick={() => setEnhance((v) => !v)}
            aria-label="Toggle prompt enhancer"
          >
            <span className="switch-thumb" />
          </button>
        </div>
        <div className="field">
          <label htmlFor="img-neg">Negative Prompt</label>
          <input
            id="img-neg"
            className="input"
            value={negative}
            onChange={(e) => setNegative(e.target.value)}
          />
        </div>
        <div className="form-grid-2">
          <div className="field">
            <label htmlFor="img-size">Resolution</label>
            <select
              id="img-size"
              className="select"
              value={size}
              onChange={(e) => setSize(Number(e.target.value))}
            >
              <option value={512}>512 × 512 (Fast CPU/GPU)</option>
              <option value={768}>768 × 768 (Balanced)</option>
              <option value={1024}>1024 × 1024 (High)</option>
            </select>
          </div>
          <div className="field">
            <label htmlFor="img-steps">Steps ({steps})</label>
            <input
              id="img-steps"
              className="input"
              type="number"
              min={4}
              max={50}
              value={steps}
              onChange={(e) => setSteps(Number(e.target.value))}
            />
          </div>
        </div>
        <div style={{ display: "flex", justifyContent: "flex-end", marginTop: 4 }}>
          <button
            type="button"
            className="btn primary"
            disabled={generating || !prompt.trim()}
            onClick={generate}
          >
            <Sparkles size={15} />
            {generating ? "Generating locally…" : "Generate Locally"}
          </button>
        </div>
      </div>
    </div>
  );
}
