import { useEffect, useRef, useState } from 'react';
import useReducedMotion from '../../hooks/useReducedMotion';

// Real finding categories from RAISE's Python data quality engine
const ANOMALY_SAMPLES = [
  { tag: 'PII · contact_email', field: 'contact_email', value: 'j.doe@clinic.org' },
  { tag: 'outlier · IQR z=4.2', field: 'patient_age', value: '187' },
  { tag: 'missing · NULL cell', field: 'dosage_mg', value: 'NULL' },
  { tag: 'enum · invalid_arm', field: 'study_arm', value: '"Control_X"' },
  { tag: 'date · inverted_range', field: 'end_date', value: '2021 < 2024' },
  { tag: 'maDMP · personal_data', field: 'national_id', value: 'declared=no' },
];

const VERIFIED_SAMPLES = [
  { field: 'systolic_bp', value: '122 mmHg' },
  { field: 'cohort_id', value: 'EU-0419' },
  { field: 'visit_date', value: '2025-11-04' },
  { field: 'dosage_mg', value: '50.0' },
  { field: 'consent_ok', value: 'true' },
];

// Semantic colors matching our "Color is Data" Deep Ink stage palette
const COLORS = {
  bg: '#0b141c',
  grid: 'rgba(148, 184, 208, 0.07)',
  rail: 'rgba(52, 227, 160, 0.08)',
  raw: '#7c93a6',
  plan: '#60a5fa',
  teal: '#2dd4bf',
  investigate: '#fbbf24',
  anomaly: '#ff6b5b',
  verified: '#34e3a0',
  textLight: '#eef4f8',
  textMuted: '#89a1b5',
};

const LANE_COUNT = 8;

// Creates a single data-row particle with deterministic lane and role
function createParticle(width, height, index, startRandomX = false) {
  const lane = index % LANE_COUNT;
  const topPad = 56;
  const bottomPad = 42;
  const laneSpacing = (height - topPad - bottomPad) / (LANE_COUNT - 1);
  const targetY = topPad + lane * laneSpacing;

  const isAnomaly = index % 9 === 2;
  const isMissing = !isAnomaly && index % 11 === 4;
  const sample = isAnomaly
    ? ANOMALY_SAMPLES[index % ANOMALY_SAMPLES.length]
    : VERIFIED_SAMPLES[index % VERIFIED_SAMPLES.length];

  return {
    id: index,
    rowNum: 100 + ((index * 17) % 880),
    lane,
    x: startRandomX ? Math.random() * width : -Math.random() * width * 0.25,
    y: targetY + (Math.random() - 0.5) * 26,
    targetY,
    speed: 0.7 + (index % 5) * 0.16,
    phase: Math.random() * Math.PI * 2,
    jitterAmp: 7 + (index % 4) * 3.5,
    radius: isAnomaly ? 3.6 : 2.6,
    isAnomaly,
    isMissing,
    sample,
    crossedAt: 0,
    showTag: isAnomaly && index % 27 === 2,
  };
}

export default function VerificationGate({ onStatsUpdate }) {
  const prefersReduced = useReducedMotion();
  const containerRef = useRef(null);
  const canvasRef = useRef(null);
  const mouseRef = useRef({ x: -999, y: -999, active: false });
  const [activePhase, setActivePhase] = useState(0);

  useEffect(() => {
    const canvas = canvasRef.current;
    const container = containerRef.current;
    if (!canvas || !container) return undefined;

    const ctx = canvas.getContext('2d');
    if (!ctx) return undefined;

    let width = container.clientWidth;
    let height = width < 640 ? 270 : 340;
    let dpr = Math.min(window.devicePixelRatio || 1, 2);
    let particles = [];
    let rafId = null;
    let isInView = true;
    let isTabVisible = !document.hidden;
    let scanPulseY = 0;
    let frameCount = 0;
    let flaggedCounter = 3;

    // Resizes canvas crisply for Retina displays and re-seeds particles
    const setupCanvas = () => {
      width = container.clientWidth;
      height = width < 640 ? 270 : 340;
      dpr = Math.min(window.devicePixelRatio || 1, 2);

      canvas.width = Math.floor(width * dpr);
      canvas.height = Math.floor(height * dpr);
      canvas.style.width = `${width}px`;
      canvas.style.height = `${height}px`;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

      // Fewer particles on narrow mobile screens for smooth 60fps performance
      const count = width < 640 ? 84 : 152;
      particles = Array.from({ length: count }, (_, i) =>
        createParticle(width, height, i, true)
      );
    };

    setupCanvas();

    // Draws a rounded pill badge directly on the canvas for flagged anomalies or hover inspection
    const drawBadge = (x, y, text, borderColor, bgColor, textColor) => {
      ctx.font = '500 11px "IBM Plex Mono", ui-monospace, monospace';
      const padX = 8;
      const boxH = 22;
      const textW = ctx.measureText(text).width;
      const boxW = textW + padX * 2;

      // Keep badge inside horizontal bounds of the canvas
      const clampedX = Math.max(10, Math.min(width - boxW - 10, x - boxW / 2));
      const clampedY = Math.max(36, Math.min(height - boxH - 12, y - boxH - 10));

      ctx.save();
      ctx.beginPath();
      ctx.roundRect(clampedX, clampedY, boxW, boxH, 5);
      ctx.fillStyle = bgColor;
      ctx.fill();
      ctx.strokeStyle = borderColor;
      ctx.lineWidth = 1;
      ctx.stroke();

      ctx.fillStyle = textColor;
      ctx.textBaseline = 'middle';
      ctx.fillText(text, clampedX + padX, clampedY + boxH / 2 + 0.5);
      ctx.restore();
    };

    // Renders a single frame of the Verification Gate
    const renderFrame = (timeMs, isStatic = false) => {
      const gateX = width * 0.48;
      ctx.clearRect(0, 0, width, height);

      // 1. Subtle background grid & zone tinting
      ctx.fillStyle = COLORS.bg;
      ctx.fillRect(0, 0, width, height);

      // Verified zone soft mint ambient glow on the right side
      const rightGlow = ctx.createLinearGradient(gateX, 0, width, 0);
      rightGlow.addColorStop(0, 'rgba(45, 212, 191, 0.06)');
      rightGlow.addColorStop(0.5, 'rgba(52, 227, 160, 0.03)');
      rightGlow.addColorStop(1, 'rgba(52, 227, 160, 0)');
      ctx.fillStyle = rightGlow;
      ctx.fillRect(gateX, 0, width - gateX, height);

      // Horizontal rails on the verified right half (aligned data columns)
      const topPad = 56;
      const bottomPad = 42;
      const laneSpacing = (height - topPad - bottomPad) / (LANE_COUNT - 1);
      ctx.strokeStyle = COLORS.rail;
      ctx.lineWidth = 1;
      for (let i = 0; i < LANE_COUNT; i += 1) {
        const ly = topPad + i * laneSpacing;
        ctx.beginPath();
        ctx.moveTo(gateX + 6, ly);
        ctx.lineTo(width - 16, ly);
        ctx.stroke();
      }

      // Subtle vertical measurement grid ticks on the left ingest half
      ctx.strokeStyle = COLORS.grid;
      for (let gx = 32; gx < gateX - 20; gx += 44) {
        ctx.beginPath();
        ctx.moveTo(gx, 34);
        ctx.lineTo(gx, height - 20);
        ctx.stroke();
      }

      // 2. Zone header labels inside the canvas
      ctx.font = '500 10px "IBM Plex Mono", ui-monospace, monospace';
      ctx.textBaseline = 'top';
      ctx.fillStyle = COLORS.textMuted;
      ctx.fillText('INGEST · RAW CSV STREAM', 16, 14);

      ctx.fillStyle = COLORS.teal;
      const gateLabel = 'GATE · maDMP + 20 TOOLS';
      const gateLabelW = ctx.measureText(gateLabel).width;
      ctx.fillText(gateLabel, gateX - gateLabelW / 2, 14);

      ctx.fillStyle = COLORS.verified;
      const rightLabel = 'VERIFIED · FAIR READY';
      const rightLabelW = ctx.measureText(rightLabel).width;
      ctx.fillText(rightLabel, width - rightLabelW - 16, 14);

      // 3. Central Verification Gate scan beam
      const beamGrad = ctx.createLinearGradient(gateX - 28, 0, gateX + 28, 0);
      beamGrad.addColorStop(0, 'rgba(45, 212, 191, 0)');
      beamGrad.addColorStop(0.5, 'rgba(45, 212, 191, 0.16)');
      beamGrad.addColorStop(1, 'rgba(45, 212, 191, 0)');
      ctx.fillStyle = beamGrad;
      ctx.fillRect(gateX - 28, 32, 56, height - 48);

      ctx.strokeStyle = 'rgba(45, 212, 191, 0.72)';
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.moveTo(gateX, 34);
      ctx.lineTo(gateX, height - 16);
      ctx.stroke();

      // Traveling scan pulse along the vertical gate line
      scanPulseY = isStatic
        ? height * 0.45
        : 40 + ((Math.sin(timeMs * 0.0022) + 1) * 0.5) * (height - 64);

      const pulseGlow = ctx.createRadialGradient(gateX, scanPulseY, 0, gateX, scanPulseY, 26);
      pulseGlow.addColorStop(0, 'rgba(96, 165, 250, 0.75)');
      pulseGlow.addColorStop(0.5, 'rgba(45, 212, 191, 0.28)');
      pulseGlow.addColorStop(1, 'rgba(45, 212, 191, 0)');
      ctx.fillStyle = pulseGlow;
      ctx.beginPath();
      ctx.arc(gateX, scanPulseY, 26, 0, Math.PI * 2);
      ctx.fill();

      // 4. Update & render particles
      const mouse = mouseRef.current;
      let nearestParticle = null;
      let nearestDist = 72; // Max cursor lens inspection radius
      const activeBadges = [];

      for (let i = 0; i < particles.length; i += 1) {
        const p = particles[i];

        if (!isStatic) {
          const prevX = p.x;
          p.x += p.speed;

          // Wrap particle back to left edge once it leaves the right edge
          if (p.x > width + 18) {
            p.x = -12;
            p.crossedAt = 0;
          }

          // Record exact moment a particle crosses the verification gate
          if (prevX < gateX && p.x >= gateX) {
            p.crossedAt = timeMs;
            if (p.isAnomaly) {
              flaggedCounter = 3 + ((flaggedCounter - 2) % 4);
            }
          }
        }

        const passedGate = p.x >= gateX;

        // Smoothly pull jittery ingest particles onto exact column rails after crossing the gate
        if (!passedGate) {
          const wave = Math.sin(timeMs * 0.0024 + p.phase + p.x * 0.015) * p.jitterAmp;
          p.y = p.targetY + wave;
        } else {
          const distPast = Math.min(1, (p.x - gateX) / 65);
          const residualWave =
            Math.sin(timeMs * 0.0024 + p.phase + p.x * 0.015) * p.jitterAmp * (1 - distPast);
          p.y = p.targetY + residualWave;
        }

        // Apply subtle magnifying-lens deflection when the mouse cursor is near
        let drawX = p.x;
        let drawY = p.y;
        let drawR = p.radius;

        if (mouse.active && !isStatic) {
          const dx = p.x - mouse.x;
          const dy = p.y - mouse.y;
          const dist = Math.hypot(dx, dy);

          if (dist < 72) {
            const factor = 1 - dist / 72;
            drawR = p.radius + factor * 2.4;
            if (dist > 1) {
              drawX += (dx / dist) * factor * 7;
              drawY += (dy / dist) * factor * 7;
            }
            if (dist < nearestDist) {
              nearestDist = dist;
              nearestParticle = { p, drawX, drawY, passedGate };
            }
          }
        }

        // Choose particle color according to its current pipeline state
        let fillColor;
        if (!passedGate) {
          fillColor = p.x > gateX - 70 ? COLORS.plan : COLORS.raw;
        } else if (p.isAnomaly) {
          fillColor = COLORS.anomaly;
        } else if (p.isMissing) {
          fillColor = COLORS.investigate;
        } else {
          fillColor = p.lane % 2 === 0 ? COLORS.verified : COLORS.teal;
        }

        // Draw particle dot (or hollow ring for missing/NULL values)
        ctx.beginPath();
        ctx.arc(drawX, drawY, drawR, 0, Math.PI * 2);
        if (p.isMissing) {
          ctx.strokeStyle = fillColor;
          ctx.lineWidth = 1.4;
          ctx.stroke();
        } else {
          ctx.fillStyle = fillColor;
          ctx.fill();
        }

        // Draw targeting ring on flagged anomalies once past the gate
        if (passedGate && p.isAnomaly) {
          const pulseR = 7 + Math.sin(timeMs * 0.006 + p.id) * 2;
          ctx.beginPath();
          ctx.arc(drawX, drawY, pulseR, 0, Math.PI * 2);
          ctx.strokeStyle = 'rgba(255, 107, 91, 0.48)';
          ctx.lineWidth = 1.2;
          ctx.stroke();

          // Collect up to 2–3 representative anomaly badges to draw on top
          if (p.showTag && p.x > gateX + 26 && p.x < width - 70 && activeBadges.length < 2) {
            activeBadges.push({ x: drawX, y: drawY, text: p.sample.tag });
          }
        }
      }

      // 5. Render floating anomaly tags (drawn after particles so they stay crisp & readable)
      activeBadges.forEach((b) => {
        drawBadge(
          b.x,
          b.y,
          b.text,
          'rgba(255, 107, 91, 0.55)',
          'rgba(20, 14, 18, 0.92)',
          '#ffd6d1'
        );
      });

      // 6. Render cursor magnifying inspection lens & nearest-row tooltip
      if (mouse.active && !isStatic) {
        ctx.save();
        ctx.beginPath();
        ctx.arc(mouse.x, mouse.y, 58, 0, Math.PI * 2);
        ctx.strokeStyle = 'rgba(45, 212, 191, 0.35)';
        ctx.lineWidth = 1;
        ctx.setLineDash([4, 4]);
        ctx.stroke();
        ctx.setLineDash([]);

        if (nearestParticle) {
          const { p, drawX, drawY, passedGate } = nearestParticle;
          ctx.beginPath();
          ctx.arc(drawX, drawY, 8, 0, Math.PI * 2);
          ctx.strokeStyle = p.isAnomaly ? COLORS.anomaly : COLORS.verified;
          ctx.lineWidth = 1.5;
          ctx.stroke();

          const statusIcon = p.isAnomaly ? '⚠' : passedGate ? '✓' : '…';
          const tooltipText = `row ${p.rowNum} · ${p.sample.field}=${p.sample.value} ${statusIcon}`;
          drawBadge(
            drawX,
            drawY - 6,
            tooltipText,
            p.isAnomaly ? 'rgba(255, 107, 91, 0.7)' : 'rgba(45, 212, 191, 0.65)',
            'rgba(10, 18, 24, 0.96)',
            COLORS.textLight
          );
        }
        ctx.restore();
      }
    };

    // Reduced-motion mode: render one crisp representative frame with no continuous loop
    if (prefersReduced) {
      renderFrame(1800, true);
      return undefined;
    }

    // Main animation loop (throttles HUD state updates so React does not re-render every frame)
    const tick = (timeMs) => {
      if (!isInView || !isTabVisible) {
        rafId = null;
        return;
      }

      renderFrame(timeMs, false);
      frameCount += 1;

      // Update phase pill & synced hero telemetry roughly once every ~1.6 seconds
      if (frameCount % 95 === 0) {
        setActivePhase((prev) => (prev + 1) % 3);
        if (onStatsUpdate) {
          const quality = 96 - flaggedCounter;
          onStatsUpdate({ anomalies: flaggedCounter, quality });
        }
      }

      rafId = window.requestAnimationFrame(tick);
    };

    const startLoop = () => {
      if (!rafId && isInView && isTabVisible) {
        rafId = window.requestAnimationFrame(tick);
      }
    };

    // Pause animation when hero scrolls off-screen to save CPU/battery
    const observer = new IntersectionObserver(
      (entries) => {
        isInView = Boolean(entries[0]?.isIntersecting);
        if (isInView) startLoop();
      },
      { threshold: 0.05 }
    );
    observer.observe(container);

    // Pause animation when browser tab is hidden
    const handleVisibility = () => {
      isTabVisible = !document.hidden;
      if (isTabVisible) startLoop();
    };
    document.addEventListener('visibilitychange', handleVisibility);

    // Resize listener
    const handleResize = () => {
      setupCanvas();
      renderFrame(performance.now(), false);
    };
    window.addEventListener('resize', handleResize);

    startLoop();

    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      observer.disconnect();
      document.removeEventListener('visibilitychange', handleVisibility);
      window.removeEventListener('resize', handleResize);
    };
  }, [prefersReduced, onStatsUpdate]);

  const handleMouseMove = (event) => {
    const rect = event.currentTarget.getBoundingClientRect();
    mouseRef.current = {
      x: event.clientX - rect.left,
      y: event.clientY - rect.top,
      active: true,
    };
  };

  const handleMouseLeave = () => {
    mouseRef.current = { x: -999, y: -999, active: false };
  };

  return (
    <div className="gate-stage" aria-label="Live RAISE data verification visualization">
      {/* Top technical HUD bar showing active dataset and pipeline phases */}
      <div className="gate-hud">
        <div className="gate-hud-left">
          <span className="gate-live-indicator" aria-hidden="true" />
          <span className="gate-hud-file">clinical_trial.csv + maDMP.json</span>
          <span className="gate-hud-node">local_node</span>
        </div>

        <div className="gate-phases" aria-label="Pipeline phases">
          <span className={`gate-phase gate-phase--plan ${activePhase === 0 ? 'is-active' : ''}`}>
            01 Baseline
          </span>
          <span className={`gate-phase gate-phase--investigate ${activePhase === 1 ? 'is-active' : ''}`}>
            02 Agentic
          </span>
          <span className={`gate-phase gate-phase--verified ${activePhase === 2 ? 'is-active' : ''}`}>
            03 Verified
          </span>
        </div>
      </div>

      {/* Interactive HTML5 Canvas stage */}
      <div
        ref={containerRef}
        className="gate-canvas-wrap"
        onMouseMove={handleMouseMove}
        onMouseLeave={handleMouseLeave}
      >
        <canvas ref={canvasRef} className="gate-canvas" />
      </div>

      {/* Bottom semantic legend */}
      <div className="gate-footer">
        <div className="gate-legend">
          <span className="legend-chip">
            <i className="legend-dot legend-dot--raw" /> Raw rows
          </span>
          <span className="legend-chip">
            <i className="legend-dot legend-dot--plan" /> maDMP scan
          </span>
          <span className="legend-chip">
            <i className="legend-dot legend-dot--anomaly" /> Anomaly flagged
          </span>
          <span className="legend-chip">
            <i className="legend-dot legend-dot--verified" /> Verified row
          </span>
        </div>
        <span className="gate-hint">Hover over stream to inspect individual rows</span>
      </div>
    </div>
  );
}
