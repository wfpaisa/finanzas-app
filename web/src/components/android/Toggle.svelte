<script lang="ts">
  let {
    label,
    checked,
    disabled = false,
    change,
  }: {
    label: string;
    checked: boolean;
    disabled?: boolean;
    change: (active: boolean) => void;
  } = $props();
</script>

<label class="line">
  <strong>{label}</strong>
  <span class="switch">
    <input
      type="checkbox"
      role="switch"
      {disabled}
      {checked}
      onchange={(e) => {
        const next = e.currentTarget.checked;
        e.currentTarget.checked = !next;
        change(next);
      }}
    />
  </span>
</label>
