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
  <a class="card tile" href="#/library">
    <span class="emoji">📖</span>
    <span class="grow">
      <h2>Чтение</h2>
      <span class="muted small">Адаптированные книги с озвучкой диктора: перевод слова по клику, фразы и вопросы глав.</span>
    </span>
  </a>
  <a class="card tile" href="#/listen">
    <span class="emoji">🎧</span>
    <span class="grow">
      <h2>Тренажёр слуха</h2>
      <span class="muted small">Понять, что вам говорят: диктант и реплики продавцов, врачей, чиновников.</span>
    </span>
  </a>

  <p class="small muted">
    Веб-версия не меняет прогресс на телефоне: повторение, «＋ учить» и результаты упражнений пока только там; место в книге запоминается в этом браузере. Разговоры попадают в журнал
    на Mac, как и с телефона.
  </p>
</div>

<style>
  header { display: flex; flex-direction: column; gap: 0.3rem; margin-bottom: 0.5rem; }
  .tile { display: flex; gap: 0.9rem; align-items: center; color: inherit; text-decoration: none; }
  a.tile:hover { border-color: var(--primary); }
  .tile .emoji { font-size: 1.8rem; }
  .tile h2 { margin-bottom: 0.15rem; }
</style>
