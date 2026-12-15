import { createElement, useState, type ComponentType, type ReactElement } from "react";

/**
 * Code-splitting for the big views that are rarely the first thing opened (Settings, Replay, podcasts, ...), so the
 * phone parses less JavaScript before the first screen. Unlike React.lazy, once the chunk has been loaded (the app
 * preloads them while idle, after the intro, and again when the menu opens) the view renders synchronously: no Suspense
 * flash, no extra frame, so opening a page looks and animates exactly as it did when everything was bundled up front.
 *
 * Until then the first render suspends (a <Suspense> boundary must sit above it) and resumes when the chunk arrives.
 * A chunk that fails to load shows a small "Try again" panel in the page instead of throwing to the full-screen error
 * boundary, and trying again fetches it afresh.
 */
export interface LazyView<P> {
  (props: P): ReactElement | null;
  preload: () => Promise<void>;
}

/** Every split view, in the order they were declared, for warmLazyViews(). */
const registry: Array<() => Promise<void>> = [];

const idle = (fn: () => void): void => {
  if (typeof window.requestIdleCallback === "function") window.requestIdleCallback(fn, { timeout: 1500 });
  else window.setTimeout(fn, 200);
};

let warming = false;
/**
 * Loads every split view, one at a time, whenever the main thread is idle. Safe to call again (the menu does, the moment
 * it opens): it only ever runs once, and a view that is already loaded costs nothing.
 */
export function warmLazyViews(): void {
  if (warming) return;
  warming = true;
  let i = 0;
  const next = (): void => {
    const load = registry[i++];
    if (!load) return;
    void load().then(() => idle(next));
  };
  idle(next);
}

function LoadFailed({ retry }: { retry: () => void }): ReactElement {
  return (
    <div className="py-20 text-center">
      <p className="text-sm text-ink-dim">This page could not be loaded.</p>
      <button
        type="button"
        onClick={retry}
        className="mt-5 px-5 py-2.5 rounded-full bg-primary text-on-primary text-sm font-medium hover:brightness-110 transition-colors"
      >
        Try again
      </button>
    </div>
  );
}

export function lazyView<P extends object>(load: () => Promise<ComponentType<P>>): LazyView<P> {
  let loaded: ComponentType<P> | null = null;
  let pending: Promise<void> | null = null;
  let failed = false;

  const preload = (): Promise<void> => {
    pending ??= load().then(
      (component) => {
        loaded = component;
        failed = false;
      },
      () => {
        failed = true;
      },
    );
    return pending;
  };
  registry.push(preload);

  const View = ((props: P): ReactElement | null => {
    const [, again] = useState(0);
    if (loaded) return createElement(loaded as ComponentType<object>, props);
    if (failed) {
      return (
        <LoadFailed
          retry={() => {
            failed = false;
            pending = null;
            again((n) => n + 1);
          }}
        />
      );
    }
    throw preload();
  }) as LazyView<P>;
  View.preload = preload;
  return View;
}
