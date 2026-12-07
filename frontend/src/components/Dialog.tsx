import { useEffect, useRef } from "react";
import type { ReactNode } from "react";
export function Dialog({ title, children, onClose }: { title: string; children: ReactNode; onClose: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const previous = document.activeElement as HTMLElement | null;
    ref.current?.showModal();
    return () => {
      ref.current?.close();
      if (previous?.isConnected) previous.focus(); else document.getElementById("main")?.focus();
    };
  }, []);
  return <dialog ref={ref} aria-labelledby="dialog-title" onCancel={event => { event.preventDefault(); onClose(); }}>
    <header className="dialog-header"><h2 id="dialog-title">{title}</h2><button type="button" className="btn btn-text" onClick={onClose} aria-label="关闭">关闭</button></header>
    <div className="dialog-content">{children}</div>
  </dialog>;
}
