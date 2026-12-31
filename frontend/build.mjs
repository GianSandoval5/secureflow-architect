import { build } from "esbuild";
import { transformFileAsync } from "@babel/core";
import linker from "@angular/compiler-cli/linker/babel";
import { copyFile, mkdir } from "node:fs/promises";

await mkdir("dist", { recursive: true });
await build({
  entryPoints: ["out/main.js"],
  outfile: "dist/app.js",
  bundle: true,
  format: "esm",
  minify: true,
  target: "es2022",
  define: { ngDevMode: "false", ngJitMode: "false" },
  plugins: [
    {
      name: "angular-linker",
      setup(builder) {
        builder.onLoad({ filter: /@angular.*\.mjs$/ }, async ({ path }) => {
          const result = await transformFileAsync(path, {
            plugins: [linker],
            configFile: false,
            babelrc: false,
            compact: true,
          });
          return { contents: result.code, loader: "js" };
        });
      },
    },
  ],
});
for (const file of ["index.html", "style.css"])
  await copyFile("src/" + file, "dist/" + file);
