import { readFileSync } from 'node:fs';
import { join } from 'node:path';

// Local design prototypes can live under public/demo-*. Only ship the two sites' own assets.
export function publicAssets(site) {
  let directory;
  return {
    name: 'site-public-assets',
    apply: 'build',
    config: () => ({ build: { copyPublicDir: false } }),
    configResolved(config) { directory = config.publicDir; },
    generateBundle() {
      const publish = fileName => {
        const source = readFileSync(join(directory, fileName));
        this.emitFile({ type: 'asset', fileName, source });
        return source;
      };
      publish('favicon.svg');
      if (site === 'user') {
        const folder = 'assets/inspiration/';
        const gallery = JSON.parse(publish(folder + 'manifest.json').toString('utf8'));
        for (const { file } of gallery.items) {
          if (!/^[a-z]+-\d{2}\.webp$/.test(file)) throw new Error('Invalid gallery filename');
          publish(folder + file);
        }
      }
    }
  };
}
