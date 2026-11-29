<script lang="ts">
  import { login } from '../lib/api.svelte'

  let code = $state('')
  let busy = $state(false)
  let wrong = $state(false)

  async function submit(e: SubmitEvent) {
    e.preventDefault()
    busy = true
    wrong = !(await login(code))
    busy = false
  }
</script>

<div class="page login">
  <h1>Lectura</h1>
  <p class="muted">
    Введите код сервера — тот же, что и для телефона. Он напечатан в окне сервера при запуске
    (Lectura Server.command).
  </p>
  <form class="row" onsubmit={submit}>
    <input type="password" inputmode="numeric" autocomplete="off" maxlength="6" placeholder="6 цифр" bind:value={code} />
    <button class="primary" disabled={busy || code.trim().length < 6}>Войти</button>
  </form>
  {#if wrong}<p class="error">Код не подошёл (или сервер не запущен).</p>{/if}
</div>

<style>
  .login { max-width: 420px; padding-top: 18vh; }
  input { letter-spacing: 0.3em; font-size: 1.2rem; }
</style>
