import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// In development the API runs on :8080 (./gradlew :api:bootRun); Vite proxies /api to it.
export default defineConfig({
  plugins: [react()],
  server: { proxy: { "/api": "http://localhost:8080" } },
  build: {
    outDir: "dist",
    sourcemap: false,
    // The editor is most of the bundle and changes less often than the app, so it gets its own cached file.
    rollupOptions: { output: { manualChunks: { codemirror: ["@codemirror/view", "@codemirror/state",
      "@codemirror/language", "@codemirror/lint", "@codemirror/commands"] } } },
  },
});
