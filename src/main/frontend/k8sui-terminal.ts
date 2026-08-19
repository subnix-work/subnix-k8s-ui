import { LitElement, html, css } from 'lit';
import { customElement } from 'lit/decorators.js';
import { Terminal } from '@xterm/xterm';
import { FitAddon } from '@xterm/addon-fit';
// `?inline` (not a plain side-effect import): xterm.css needs to land
// INSIDE this element's shadow root (via `static styles` below), not
// injected into the global document head the way a plain import would --
// Shadow DOM's whole point is that global styles do NOT penetrate it, so
// xterm's own required base styles (row/canvas positioning, etc.) would
// otherwise silently never apply, rendering a visually broken/near-empty
// terminal despite the component itself being correctly sized (found live:
// the host element and its internal .xterm-viewport both measured the
// right pixel dimensions via getBoundingClientRect(), yet nothing visible
// rendered beyond the text cursor -- classic symptom of missing styles,
// not a sizing bug).
import xtermCss from '@xterm/xterm/css/xterm.css?inline';

/**
 * Thin xterm.js wrapper for PodExecDialog (Phase 8). Forwards keystrokes as
 * a `terminal-input` CustomEvent (Java side listens via
 * getElement().addEventListener); output is pushed in via the `write(data)`
 * JS function, called from Java through element.callJsFunction("write", ...).
 * No local PTY -- the remote container's PTY (kubectl exec -i, tty:true
 * server-side) is what actually interprets control sequences typed here;
 * this is just the terminal emulator rendering both directions.
 */
@customElement('k8sui-terminal')
export class TinoxTerminal extends LitElement {
  static styles = [
    xtermCss,
    css`
      :host {
        display: block;
        width: 100%;
        height: 100%;
      }
      #container {
        width: 100%;
        height: 100%;
      }
    `,
  ];

  private term?: Terminal;
  private fitAddon?: FitAddon;

  firstUpdated() {
    const container = this.shadowRoot!.getElementById('container')!;
    this.term = new Terminal({
      convertEol: true,
      fontFamily: "'JetBrains Mono', ui-monospace, monospace",
      fontSize: 13,
      theme: {
        background: '#070b14',
        foreground: '#e2e8f0',
        cursor: '#22d3ee',
        selectionBackground: 'rgba(34, 211, 238, 0.3)',
      },
    });
    this.fitAddon = new FitAddon();
    this.term.loadAddon(this.fitAddon);
    this.term.open(container);
    this.term.onData((data: string) => {
      this.dispatchEvent(new CustomEvent('terminal-input', { detail: { data } }));
    });
    // The initial fit() needs the host element to already have its real,
    // final layout size -- calling it synchronously here can measure a
    // 0x0 (or pre-transition) container inside a freshly-opened Vaadin
    // Dialog, permanently locking the terminal to a near-zero size since
    // nothing else ever triggers a re-fit afterward. Deferred one frame
    // (layout has settled by then) and re-armed on every subsequent
    // resize via ResizeObserver.
    requestAnimationFrame(() => this.fitAddon?.fit());
    const resizeObserver = new ResizeObserver(() => this.fitAddon?.fit());
    resizeObserver.observe(this);
  }

  write(data: string) {
    this.term?.write(data);
  }

  render() {
    return html`<div id="container"></div>`;
  }
}
