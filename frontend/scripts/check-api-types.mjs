import { existsSync, readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import openapiTS, { astToString, COMMENT_HEADER } from 'openapi-typescript';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const specPath = resolve(root, 'openapi.json');
const outputPath = resolve(root, 'src/types/api/schema.d.ts');

if (!existsSync(specPath)) {
  console.error('Missing frontend/openapi.json. Generate it from the backend with "mvn verify -Dopenapi.update=true".');
  process.exit(1);
}

const schema = JSON.parse(readFileSync(specPath, 'utf8'));
const ast = await openapiTS(schema);
const expected = `${COMMENT_HEADER}${astToString(ast)}`;
const normalise = (text) => text.replace(/\r\n/g, '\n');

if (!existsSync(outputPath)) {
  console.error('Missing src/types/api/schema.d.ts. Run "npm run gen:api".');
  process.exit(1);
}

const current = readFileSync(outputPath, 'utf8');
if (normalise(current) !== normalise(expected)) {
  console.error('Generated API types are out of date with frontend/openapi.json. Run "npm run gen:api" and commit the result.');
  process.exit(1);
}

console.log('Generated API types match frontend/openapi.json.');
