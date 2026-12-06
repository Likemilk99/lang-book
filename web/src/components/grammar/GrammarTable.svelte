<script lang="ts">
  // A grammar table (GrammarCommon.GrammarTable): the first row is the header; a wide one scrolls sideways.
  import Rich from './Rich.svelte'

  let { rows }: { rows: string[][] } = $props()
  const cols = $derived(Math.max(0, ...rows.map((r) => r.length)))
  const firstColHead = $derived(!(rows[0]?.[0] ?? '').trim())
</script>

{#if rows.length && cols}
  <div class="scroll">
    <table>
      <thead>
        <tr>{#each { length: cols } as _, c (c)}<th><Rich text={rows[0][c] ?? ''} /></th>{/each}</tr>
      </thead>
      <tbody>
        {#each rows.slice(1) as row, r (r)}
          <tr>
            {#each { length: cols } as _, c (c)}
              <td class:head={c === 0 && firstColHead}><Rich text={row[c] ?? ''} /></td>
            {/each}
          </tr>
        {/each}
      </tbody>
    </table>
  </div>
{/if}

<style>
  .scroll { overflow-x: auto; border: 1px solid var(--border); border-radius: 10px; }
  table { border-collapse: collapse; min-width: 100%; }
  th, td { border: 0.5px solid var(--border); padding: 0.4rem 0.7rem; text-align: left; vertical-align: top; max-width: 15rem; }
  th { background: var(--primary-soft); }
  tbody tr:nth-child(even) { background: var(--surface-2); }
  .head { font-weight: 700; }
</style>
