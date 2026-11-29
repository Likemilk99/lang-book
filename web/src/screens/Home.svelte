<script lang="ts">
  import { conn } from '../lib/api.svelte'
  import { chat } from '../lib/chat.svelte'
  import { settings } from '../lib/settings.svelte'
  import Status from '../components/Status.svelte'
  import TopicOfDay from '../components/TopicOfDay.svelte'

  $effect(() => {
    if (!conn.online) return
    void chat.refreshStats()
    void chat.autoSuggest(settings.level)
  })
</script>

<div class="page">
  <header>
    <h1>Lectura</h1>
    <Status />
  </header>

  <TopicOfDay />

  <a class="card tile" href="#/chat">
    <span class="emoji">💬</span>
    <span class="grow">
      <h2>Живой разговор</h2>
      <span class="muted small">Сцена с персонажем на вашем уровне: голосом или текстом, с подсказками и ❓.</span>
    </span>
  </a>
  <div class="card tile soon">
    <span class="emoji">📖</span>
    <span class="grow">
      <h2>Чтение</h2>
      <span class="muted small">Скоро: адаптированные книги с озвучкой.</span>
    </span>
  </div>
  <div class="card tile soon">
    <span class="emoji">🎧</span>
    <span class="grow">
      <h2>Тренажёр слуха</h2>
      <span class="muted small">Скоро: диктант и «понять на слух».</span>
    </span>
  </div>

  <p class="small muted">
    Веб-версия не меняет прогресс на телефоне: повторение и «＋ учить» пока только там. Разговоры попадают в журнал
    на Mac, как и с телефона.
  </p>
</div>

<style>
  header { display: flex; flex-direction: column; gap: 0.3rem; margin-bottom: 0.5rem; }
  .tile { display: flex; gap: 0.9rem; align-items: center; color: inherit; text-decoration: none; }
  a.tile:hover { border-color: var(--primary); }
  .tile .emoji { font-size: 1.8rem; }
  .tile h2 { margin-bottom: 0.15rem; }
  .soon { opacity: 0.55; }
</style>
