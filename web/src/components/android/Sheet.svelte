<script lang="ts">
  import { onMount, type Snippet } from "svelte";
  import { closeOnBack } from "../../lib/router.svelte";
  import { Modal } from "../ui";

  let { title, close, children }: { title: string; close: () => void; children: Snippet } = $props();
  const previous = document.activeElement;
  let body: HTMLDivElement;
  onMount(() => {
    const remove = closeOnBack(() => close());
    const panel = body.closest<HTMLElement>(".modal-panel")!;
    function trap(e: KeyboardEvent) {
      if (e.key !== "Tab" || !panel.contains(document.activeElement)) return;
      const controls = Array.from(
        panel.querySelectorAll<HTMLElement>(
          "button:enabled,select:enabled,input:enabled,textarea:enabled,a[href],summary",
        ),
      ).filter((node) => node.getClientRects().length);
      const first = controls[0],
        last = controls.at(-1);
      if (e.shiftKey && (document.activeElement === first || document.activeElement === panel)) {
        e.preventDefault();
        last?.focus();
      } else if (!e.shiftKey && document.activeElement === last) {
        e.preventDefault();
        first?.focus();
      }
    }
    window.addEventListener("keydown", trap);
    return () => {
      window.removeEventListener("keydown", trap);
      remove();
      if (previous instanceof HTMLElement) previous.focus();
    };
  });
</script>

<Modal open {title} onClose={close} class="phone-sheet">
  <div class="phone" bind:this={body}>{@render children()}</div>
</Modal>
