import { createElement, type ComponentType, type ReactElement } from "react";

/**
 * Code-splitting for the big views that are rarely the first thing opened (Settings, Replay, podcasts, ...), so the
 * phone parses less JavaScript before the first screen. Unlike React.lazy, once the chunk has been loaded (the app
 * preloads them while idle, after the intro) the view renders synchronously: no Suspense flash, no extra frame, so
 * opening a page looks and animates exactly as it did when everything was bundled up front.
 *
 * Until then the first render suspends (a <Suspense> boundary must sit above it) and resumes when the chunk arrives.
 */
export interface LazyView<P> {
  (props: P): ReactElement | null;
  preload: () => Promise<void>;
}

export function lazyView<P extends object>(load: () => Promise<ComponentType<P>>): LazyView<P> {
  let loaded: ComponentType<P> | null = null;
  let pending: Promise<void> | null = null;
  let failure: unknown = null;

  const preload = (): Promise<void> => {
    pending ??= load().then(
      (component) => {
        loaded = component;
      },
      (error: unknown) => {
        failure = error;
      },
    );
    return pending;
  };

  const View = ((props: P): ReactElement | null => {
    if (loaded) return createElement(loaded as ComponentType<object>, props);
    // A chunk that failed to load surfaces in the error boundary once, instead of retrying forever; the next
    // navigation tries the chunk again.
    if (failure) {
      const error = failure;
      failure = null;
      pending = null;
      throw error;
    }
    throw preload();
  }) as LazyView<P>;
  View.preload = preload;
  return View;
}
