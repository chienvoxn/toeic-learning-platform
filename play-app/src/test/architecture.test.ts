import fs from 'fs';
import path from 'path';

const SRC_DIR = path.resolve(__dirname, '..');

function walkTsFiles(dir: string): string[] {
  const results: string[] = [];
  if (!fs.existsSync(dir)) return results;

  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const fullPath = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...walkTsFiles(fullPath));
    } else if (/\.(ts|tsx)$/.test(entry.name)) {
      results.push(fullPath);
    }
  }
  return results;
}

function getImports(content: string): string[] {
  const imports: string[] = [];
  const regex = /from\s+['"]([^'"]+)['"]/g;
  let match: RegExpExecArray | null;
  while ((match = regex.exec(content)) !== null) {
    imports.push(match[1]);
  }
  return imports;
}

describe('Atomic Design & Theme Architecture Rules', () => {
  const allSrcFiles = walkTsFiles(SRC_DIR).filter(
    (f) => !f.includes(`${path.sep}test${path.sep}`)
  );

  it('enforces Atomic Design layer import boundaries', () => {
    const forbiddenByLayer: Record<string, string[]> = {
      atoms: ['molecules', 'organisms', 'templates', 'features', 'api'],
      molecules: ['organisms', 'templates', 'features', 'api'],
      organisms: ['templates', 'features', 'api'],
      templates: ['features', 'api'],
    };

    const violations: string[] = [];

    for (const file of allSrcFiles) {
      const rel = path.relative(SRC_DIR, file).replace(/\\/g, '/');
      const layer = Object.keys(forbiddenByLayer).find((l) =>
        rel.startsWith(`components/${l}/`)
      );
      if (!layer) continue;

      const content = fs.readFileSync(file, 'utf8');
      const imports = getImports(content);

      for (const imp of imports) {
        for (const forbidden of forbiddenByLayer[layer]) {
          if (
            imp.includes(`/${forbidden}`) ||
            imp.startsWith(`@/${forbidden}`) ||
            imp.startsWith(`@/components/${forbidden}`)
          ) {
            violations.push(`${rel} imports forbidden layer "${forbidden}" via "${imp}"`);
          }
        }
      }
    }

    expect(violations).toEqual([]);
  });

  it('forbids data hooks inside components/ and api/ and lib/', () => {
    const violations: string[] = [];
    const dataHookPattern = /\b(useQuery|useMutation|useGameMe|useAuth)\b/;

    for (const file of allSrcFiles) {
      const rel = path.relative(SRC_DIR, file).replace(/\\/g, '/');
      if (rel.startsWith('features/')) continue;

      const content = fs.readFileSync(file, 'utf8');
      if (dataHookPattern.test(content)) {
        violations.push(`${rel} uses a data hook outside features/ or app/`);
      }
    }

    expect(violations).toEqual([]);
  });

  it('forbids hardcoded hex/rgb/hsl colors outside src/theme/', () => {
    const violations: string[] = [];
    const colorPattern = /(#[0-9a-fA-F]{3,8}\b|\b(?:rgb|rgba|hsl|hsla)\s*\()/;

    for (const file of allSrcFiles) {
      const rel = path.relative(SRC_DIR, file).replace(/\\/g, '/');
      if (rel.startsWith('theme/')) continue;

      const content = fs.readFileSync(file, 'utf8');
      if (colorPattern.test(content)) {
        violations.push(`${rel} contains hardcoded color literal`);
      }
    }

    expect(violations).toEqual([]);
  });

  it('forbids hardcoded numeric spacing/radius/fontSize outside src/theme/', () => {
    const violations: string[] = [];
    const numericStyleProp =
      /\b(padding|paddingTop|paddingBottom|paddingLeft|paddingRight|paddingHorizontal|paddingVertical|margin|marginTop|marginBottom|marginLeft|marginRight|marginHorizontal|marginVertical|gap|borderRadius|fontSize)\s*:\s*\d+/;

    for (const file of allSrcFiles) {
      const rel = path.relative(SRC_DIR, file).replace(/\\/g, '/');
      if (rel.startsWith('theme/')) continue;

      const content = fs.readFileSync(file, 'utf8');
      if (numericStyleProp.test(content)) {
        violations.push(`${rel} contains hardcoded numeric spacing/typography`);
      }
    }

    expect(violations).toEqual([]);
  });
});
