/// <reference types="vitest/config" />
import { svelte } from '@sveltejs/vite-plugin-svelte'
import { defineConfig } from 'vite'

// `npm run dev` serves the page with hot reload and sends the API to the running server (pipeline/server.py).
const server = 'http://localhost:8765'

export default defineConfig({
  plugins: [svelte()],
  server: {
    proxy: {
      '/web/': server,
      '/chat/': server,
      '/ws': { target: server, ws: true },
    },
  },
  test: { environment: 'node' },
})
