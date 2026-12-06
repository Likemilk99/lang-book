<script lang="ts">
  import { conn } from '../lib/api.svelte'
  import { chat } from '../lib/chat.svelte'
  import { progress } from '../lib/progress.svelte'
  import { settings } from '../lib/settings.svelte'
  import { isDue } from '../lib/grammar'
  import Status from '../components/Status.svelte'
  import TopicOfDay from '../components/TopicOfDay.svelte'
  import ThemeToggle from '../components/ThemeToggle.svelte'

  $effect(() => {
    if (!conn.online) return
    void chat.refreshStats()
    void chat.autoSuggest(settings.level)
    void progress.load()
  })

  const due = $derived(progress.loaded ? progress.due().length : 0)
  const grammarDue = $derived(progress.loaded ? [...progress.grammar.values()].filter((g) => isDue(g, Date.now())).length : 0)
</script>

<div class="page">
  <header>
    <div class="row"><h1 class="grow">Lectura</h1><ThemeToggle /></div>
    <Status />
  </header>

  <TopicOfDay />

  <a class="card tile" href="#/review">
    <span class="emoji">🔁</span>
    <span class="grow">
      <h2>Повторение{due ? ` · ${due}` : ''}</h2>
      <span class="muted small">
        {progress.loaded && !progress.empty
          ? due ? `Пора повторить: ${due}. Ответы уходят на телефон.` : 'Сейчас повторять нечего — можно потренироваться.'
          : 'Ваши карточки с телефона: та же сессия, что в приложении.'}
      </span>
    </span>
  </a>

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
  <a class="card tile" href="#/grammar">
    <span class="emoji">📐</span>
    <span class="grow">
      <h2>Грамматика{grammarDue ? ` · ${grammarDue}` : ''}</h2>
      <span class="muted small">
        {grammarDue ? `Пора повторить тем: ${grammarDue}. ` : ''}Темы A1–B2 с объяснением и практикой, как в приложении.
      </span>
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
    Повторение, грамматика и «＋ учить» общие с телефоном: он забирает ваши ответы, когда дома открывается приложение (и раз в час
    в фоне). Разговоры попадают в журнал на Mac, как и с телефона.
  </p>
</div>

<style>
  header { display: flex; flex-direction: column; gap: 0.3rem; margin-bottom: 0.5rem; }
  .tile { display: flex; gap: 0.9rem; align-items: center; color: inherit; text-decoration: none; }
  a.tile:hover { border-color: var(--primary); }
  .tile .emoji { font-size: 1.8rem; }
  .tile h2 { margin-bottom: 0.15rem; }
</style>
