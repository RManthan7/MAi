import { Radio, Sparkles } from "lucide-react";

interface VoiceOrbProps {
  state: "idle" | "listening" | "thinking";
  compact?: boolean;
  onClick?: () => void;
  title?: string;
}

export function VoiceOrb({ state, compact = false, onClick, title }: VoiceOrbProps) {
  return (
    <button
      type="button"
      className={`orb-btn ${state} ${compact ? "compact" : ""}`}
      onClick={onClick}
      title={title ?? "MAi Core"}
      aria-label={title ?? "MAi Core"}
    >
      <span className="orb-ring" aria-hidden="true" />
      {state === "thinking" ? (
        <Sparkles size={compact ? 18 : 28} />
      ) : (
        <Radio size={compact ? 18 : 28} />
      )}
    </button>
  );
}
