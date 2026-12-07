import { useState } from 'react';
import type { DailyMetricResponse } from '@/types/admin';
import { cn } from '@/utils/cn';

export interface TrendSeriesConfig {
  key: keyof Omit<DailyMetricResponse, 'date'>;
  label: string;
  color: string;
}

const CHART_WIDTH = 760;
const CHART_HEIGHT = 240;
const PAD = { top: 18, right: 20, bottom: 28, left: 42 };

/** 轻量响应式 SVG 多序列趋势折线图（适配暗色模式与悬停 Tooltip，零三方图表依赖）。 */
export function TrendChart({
  data,
  series,
}: {
  data: DailyMetricResponse[];
  series: TrendSeriesConfig[];
}) {
  const [hiddenKeys, setHiddenKeys] = useState<string[]>([]);
  const [hoverIndex, setHoverIndex] = useState<number | null>(null);

  const visibleSeries = series.filter((s) => !hiddenKeys.includes(s.key));
  const innerWidth = CHART_WIDTH - PAD.left - PAD.right;
  const innerHeight = CHART_HEIGHT - PAD.top - PAD.bottom;

  if (data.length === 0) {
    return (
      <div className="flex h-60 items-center justify-center rounded-lg border border-dashed border-slate-200 text-sm text-slate-400 dark:border-slate-700">
        暂无趋势数据
      </div>
    );
  }

  let maxVal = 0;
  for (const row of data) {
    for (const s of visibleSeries) {
      const val = Number(row[s.key] ?? 0);
      if (val > maxVal) maxVal = val;
    }
  }
  const yMax = Math.max(4, Math.ceil(maxVal * 1.15));
  const yTicks = [0, 0.25, 0.5, 0.75, 1].map((r) => Math.round(yMax * r));

  const xOf = (idx: number) =>
    data.length <= 1
      ? PAD.left + innerWidth / 2
      : PAD.left + (idx / (data.length - 1)) * innerWidth;
  const yOf = (val: number) => PAD.top + innerHeight - (val / yMax) * innerHeight;

  const labelStep = Math.max(1, Math.ceil(data.length / 7));

  const toggleSeries = (key: string) => {
    setHiddenKeys((prev) =>
      prev.includes(key) ? prev.filter((k) => k !== key) : [...prev, key],
    );
  };

  const activeRow =
    hoverIndex !== null && hoverIndex >= 0 && hoverIndex < data.length
      ? data[hoverIndex]
      : null;

  return (
    <div>
      {/* 图例开关 */}
      <div className="mb-3 flex flex-wrap items-center gap-2">
        {series.map((s) => {
          const hidden = hiddenKeys.includes(s.key);
          return (
            <button
              key={s.key}
              type="button"
              onClick={() => toggleSeries(s.key)}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs font-medium transition',
                hidden
                  ? 'border-slate-200 text-slate-400 opacity-60 dark:border-slate-700'
                  : 'border-slate-200 bg-slate-50 text-slate-700 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200',
              )}
            >
              <span
                className="h-2.5 w-2.5 rounded-full"
                style={{ backgroundColor: s.color }}
              />
              {s.label}
            </button>
          );
        })}
      </div>

      {/* SVG 折线图与悬停提示 */}
      <div
        className="relative w-full"
        onMouseLeave={() => setHoverIndex(null)}
      >
        <svg
          viewBox={`0 0 ${CHART_WIDTH} ${CHART_HEIGHT}`}
          className="h-60 w-full overflow-visible select-none"
          role="img"
          aria-label="按日趋势折线图"
        >
          {/* 水平网格线与 Y 轴刻度 */}
          {yTicks.map((tick, idx) => {
            const y = yOf(tick);
            return (
              <g key={`${tick}-${idx}`}>
                <line
                  x1={PAD.left}
                  y1={y}
                  x2={CHART_WIDTH - PAD.right}
                  y2={y}
                  className="stroke-slate-200 dark:stroke-slate-800"
                  strokeDasharray="3 3"
                />
                <text
                  x={PAD.left - 8}
                  y={y + 4}
                  textAnchor="end"
                  className="fill-slate-400 text-[10px] dark:fill-slate-500"
                >
                  {tick}
                </text>
              </g>
            );
          })}

          {/* X 轴日期刻度 */}
          {data.map((row, idx) => {
            if (idx % labelStep !== 0 && idx !== data.length - 1) return null;
            return (
              <text
                key={row.date}
                x={xOf(idx)}
                y={CHART_HEIGHT - 6}
                textAnchor="middle"
                className="fill-slate-400 text-[10px] dark:fill-slate-500"
              >
                {row.date.slice(5)}
              </text>
            );
          })}

          {/* 悬停准星线 */}
          {hoverIndex !== null && (
            <line
              x1={xOf(hoverIndex)}
              y1={PAD.top}
              x2={xOf(hoverIndex)}
              y2={PAD.top + innerHeight}
              className="stroke-slate-300 dark:stroke-slate-600"
              strokeWidth={1.2}
            />
          )}

          {/* 折线 */}
          {visibleSeries.map((s) => {
            const points = data
              .map((row, idx) => `${xOf(idx)},${yOf(Number(row[s.key] ?? 0))}`)
              .join(' ');
            return (
              <g key={s.key}>
                <polyline
                  fill="none"
                  stroke={s.color}
                  strokeWidth={2}
                  strokeLinejoin="round"
                  strokeLinecap="round"
                  points={points}
                />
                {hoverIndex !== null && data[hoverIndex] && (
                  <circle
                    cx={xOf(hoverIndex)}
                    cy={yOf(Number(data[hoverIndex][s.key] ?? 0))}
                    r={4}
                    fill={s.color}
                    stroke="#fff"
                    strokeWidth={1.5}
                  />
                )}
              </g>
            );
          })}

          {/* 悬停热区柱 */}
          {data.map((row, idx) => {
            const stepW = data.length > 1 ? innerWidth / (data.length - 1) : innerWidth;
            const rectX = Math.max(PAD.left, xOf(idx) - stepW / 2);
            const rectW = Math.min(stepW, CHART_WIDTH - PAD.right - rectX);
            return (
              <rect
                key={`hit-${row.date}`}
                x={rectX}
                y={PAD.top}
                width={Math.max(4, rectW)}
                height={innerHeight}
                fill="transparent"
                onMouseEnter={() => setHoverIndex(idx)}
              />
            );
          })}
        </svg>

        {/* 悬停 Tooltip */}
        {activeRow && hoverIndex !== null && (
          <div
            className="pointer-events-none absolute top-2 z-10 min-w-40 rounded-lg border border-slate-200 bg-white/95 p-2.5 text-xs shadow-lg backdrop-blur-xs dark:border-slate-700 dark:bg-slate-900/95"
            style={{
              left:
                hoverIndex > data.length * 0.65
                  ? undefined
                  : `${Math.min(72, Math.max(4, (hoverIndex / Math.max(1, data.length - 1)) * 100))}%`,
              right:
                hoverIndex > data.length * 0.65 ? '1rem' : undefined,
            }}
          >
            <p className="mb-1.5 font-semibold text-slate-900 dark:text-slate-100">
              {activeRow.date}
            </p>
            <div className="space-y-1">
              {visibleSeries.map((s) => (
                <div
                  key={s.key}
                  className="flex items-center justify-between gap-4"
                >
                  <span className="flex items-center gap-1.5 text-slate-600 dark:text-slate-300">
                    <span
                      className="h-2 w-2 rounded-full"
                      style={{ backgroundColor: s.color }}
                    />
                    {s.label}
                  </span>
                  <span className="font-semibold text-slate-900 dark:text-slate-100">
                    {activeRow[s.key]}
                  </span>
                </div>
              ))}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
