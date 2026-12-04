"use client";

import { useLayoutEffect, useRef, useState, type ReactNode } from "react";

const inputSpace = 40;
const chipMargin = 6;

/** Counter widths are ordered from +1 to the full selection count. */
export function fitAutocompleteTags(space: number, widths: number[], counters: number[]) {
  if (widths.reduce((total, width) => total + width, 0) <= space) return -1;

  let visible = 0;
  let used = 0;
  for (const [index, width] of widths.entries()) {
    if (used > space) break;
    if (used + counters[widths.length - index - 1] <= space) visible = index;
    used += width;
  }
  return visible;
}

export const responsiveTagStyles = {
  "&.Mui-focused": { minWidth: "max-content" },
  "& .MuiAutocomplete-tag": { flexShrink: 0 },
  "& .MuiAutocomplete-inputRoot .MuiAutocomplete-input": { minWidth: inputSpace },
};

export function ResponsiveAutocompleteTags({ samples: tags, samplesKey, count, children }: {
  samples: ReactNode;
  samplesKey: string;
  count: number;
  children: (limitTags: number) => ReactNode;
}) {
  const containerRef = useRef<HTMLDivElement>(null);
  const samplesRef = useRef<HTMLDivElement>(null);
  const [visibleTags, setVisibleTags] = useState(0);

  useLayoutEffect(() => {
    const container = containerRef.current;
    const samples = samplesRef.current;
    if (!container || !samples || typeof ResizeObserver === "undefined") return;

    function measureSamples() {
      const counterSamples = samples?.lastElementChild;
      if (!samples || !counterSamples) return null;
      const chips = Array.from(samples.children).slice(0, -1);
      return {
        widths: chips.map(chip => chip.getBoundingClientRect().width + chipMargin),
        counters: Array.from(counterSamples.children, counter => counter.getBoundingClientRect().width + chipMargin),
      };
    }

    let dimensions = measureSamples();
    function fit() {
      const inputRoot = container?.querySelector<HTMLElement>(".MuiAutocomplete-inputRoot");
      if (!container || !inputRoot || !dimensions || !container.clientWidth) return;
      const style = getComputedStyle(inputRoot);
      const space = container.clientWidth - (parseFloat(style.paddingLeft) || 0) - (parseFloat(style.paddingRight) || 0) - inputSpace;
      setVisibleTags(fitAutocompleteTags(space, dimensions.widths, dimensions.counters));
    }

    fit();
    const observer = new ResizeObserver(entries => {
      if (entries.some(entry => entry.target === samples)) dimensions = measureSamples();
      fit();
    });
    observer.observe(container);
    observer.observe(samples);
    return () => observer.disconnect();
  }, [samplesKey]);

  return (
    <div ref={containerRef} className="relative min-w-32 flex-1">
      {children(visibleTags)}
      <div aria-hidden="true" inert className="invisible absolute h-0 w-0 overflow-hidden">
        <div ref={samplesRef} className="flex w-max items-center">
          {tags}
          <div className="grid">
            {Array.from({ length: count }, (_, index) => (
              <span key={index} className="col-start-1 row-start-1 justify-self-start">+{index + 1}</span>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
