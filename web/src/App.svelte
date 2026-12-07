<script lang="ts">
  import { onMount } from 'svelte'
  import { checkAuth, conn } from './lib/api.svelte'
  import { studyTimer } from './lib/studyTimer.svelte'
  import Login from './screens/Login.svelte'
  import Home from './screens/Home.svelte'
  import Chat from './screens/Chat.svelte'
  import Library from './screens/Library.svelte'
  import Reader from './screens/Reader.svelte'
  import Listen from './screens/Listen.svelte'
  import Review from './screens/Review.svelte'
  import Pairs from './screens/Pairs.svelte'
  import Grammar from './screens/Grammar.svelte'
  import GrammarTopic from './screens/GrammarTopic.svelte'
  import GrammarPractice from './screens/GrammarPractice.svelte'

  let route = $state(location.hash.replace(/^#\/?/, ''))
  $effect(() => studyTimer.setRoute(conn.authed ? route : ''))
  onMount(() => {
    void checkAuth()
    studyTimer.start()
    const on = () => (route = location.hash.replace(/^#\/?/, ''))
    addEventListener('hashchange', on)
    return () => removeEventListener('hashchange', on)
  })
</script>

{#if conn.authed === null}
  <div class="page"><span class="spinner"></span></div>
{:else if !conn.authed}
  <Login />
{:else if route === 'chat'}
  <Chat />
{:else if route === 'review'}
  <Review />
{:else if route === 'pairs'}
  <Pairs />
{:else if route === 'listen'}
  <Listen />
{:else if route === 'grammar'}
  <Grammar />
{:else if route.startsWith('grammar/') && route.endsWith('/practice')}
  {#key route}<GrammarPractice id={decodeURIComponent(route.slice(8, -9))} />{/key}
{:else if route.startsWith('grammar/')}
  {#key route}<GrammarTopic id={decodeURIComponent(route.slice(8))} />{/key}
{:else if route === 'library'}
  <Library />
{:else if route.startsWith('book/')}
  {#key route}<Reader id={decodeURIComponent(route.slice(5))} />{/key}
{:else}
  <Home />
{/if}
