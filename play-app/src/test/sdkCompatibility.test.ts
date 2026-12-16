import fs from 'fs';
import path from 'path';

function parseMajor(versionRange: string): number {
  const match = versionRange.match(/(\d+)\./);
  if (!match) {
    throw new Error(`Cannot parse major version from "${versionRange}"`);
  }
  return Number(match[1]);
}

describe('Expo SDK 52 dependency compatibility', () => {
  const rootDir = path.resolve(__dirname, '../..');
  const pkgJson = JSON.parse(
    fs.readFileSync(path.join(rootDir, 'package.json'), 'utf8'),
  ) as { dependencies: Record<string, string> };
  const bundledNativeModules = JSON.parse(
    fs.readFileSync(
      path.join(rootDir, 'node_modules/expo/bundledNativeModules.json'),
      'utf8',
    ),
  ) as Record<string, string>;

  it('pins expo-font to major version 13 (SDK 52 compatible)', () => {
    const expoFontPkg = JSON.parse(
      fs.readFileSync(
        path.join(rootDir, 'node_modules/expo-font/package.json'),
        'utf8',
      ),
    ) as { version: string };

    expect(pkgJson.dependencies['expo-font']).toBeDefined();
    expect(parseMajor(expoFontPkg.version)).toBe(13);
  });

  it('keeps all expo-* dependencies aligned with bundledNativeModules.json major versions', () => {
    const expoDeps = Object.keys(pkgJson.dependencies).filter(
      (name) => name === 'expo-font' || name.startsWith('expo-'),
    );

    for (const dep of expoDeps) {
      const expectedRange = bundledNativeModules[dep];
      if (!expectedRange) {
        continue;
      }

      const installedPkgPath = path.join(
        rootDir,
        'node_modules',
        dep,
        'package.json',
      );
      const installedPkg = JSON.parse(
        fs.readFileSync(installedPkgPath, 'utf8'),
      ) as { version: string };

      expect(parseMajor(installedPkg.version)).toBe(parseMajor(expectedRange));
    }
  });

  it('keeps query-string on CommonJS-compatible major 7 (not ESM-only >= 8)', () => {
    const queryStringPkg = JSON.parse(
      fs.readFileSync(
        path.join(rootDir, 'node_modules/query-string/package.json'),
        'utf8',
      ),
    ) as { version: string };

    expect(parseMajor(queryStringPkg.version)).toBe(7);
  });
});
