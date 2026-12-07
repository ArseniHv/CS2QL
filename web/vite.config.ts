import { defineConfig, loadEnv } from "vite";
import react from "@vitejs/plugin-react";

// In development the API runs on :8080 (./gradlew :api:bootRun); Vite proxies /api to it.
// Link previews need absolute image URLs, so index.html says __PUBLIC_URL__ and the build fills in the site's
// address from CS2QL_PUBLIC_URL (e.g. https://cs2ql.is-a.dev; compose.prod.yaml passes it). Unset, as in
// development, the URLs stay relative. loadEnv reads CS2QL_* from the environment.
export default defineConfig(({ mode }) => {
  const publicUrl = (loadEnv(mode, ".", "CS2QL_").CS2QL_PUBLIC_URL ?? "").replace(/\/+$/, "");
  return {
    plugins: [
      react(),
      { name: "public-url", transformIndexHtml: (html: string) => html.replaceAll("__PUBLIC_URL__", publicUrl) },
    ],
    server: { proxy: { "/api": "http://localhost:8080" } },
    build: {
      outDir: "dist",
      sourcemap: false,
      // The editor is most of the bundle and changes less often than the app, so it gets its own cached file.
      rollupOptions: { output: { manualChunks: { codemirror: ["@codemirror/view", "@codemirror/state",
        "@codemirror/language", "@codemirror/lint", "@codemirror/commands"] } } },
    },
  };
});
