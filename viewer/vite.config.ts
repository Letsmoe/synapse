import { svelte } from "@sveltejs/vite-plugin-svelte";
import tailwindcss from "@tailwindcss/vite";
import { defineConfig } from "vite";

const VIEWER_SERVER = "http://127.0.0.1:8770";

export default defineConfig({
  plugins: [tailwindcss(), svelte()],
  server: { host: "127.0.0.1", proxy: { "/api": VIEWER_SERVER } },
});
