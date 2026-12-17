#!/usr/bin/env node
import { COMMUNITY_LANGUAGE_SCHEMA } from '../site/cast/js/i18n.js';

const scopes = ['web', 'windows'];
const terms = Object.fromEntries(scopes.flatMap((scope) => Object.entries(COMMUNITY_LANGUAGE_SCHEMA)
  .sort(([a], [b]) => a.localeCompare(b))
  .map(([key, spec]) => [`${scope}.${key}`, spec])));
process.stdout.write(JSON.stringify({ schemaVersion: 1, terms }, null, 2) + '\n');
