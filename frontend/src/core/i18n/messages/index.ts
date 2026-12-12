// Flat key space built from the namespace files; add a namespace here and in its own file.
import { shell } from './shell';
import { canvas } from './canvas';
import { agent } from './agent';
import { conversation } from './conversation';
import { insights } from './insights';
import { demo } from './demo';
import { common } from './common';

const parts = [shell, canvas, agent, conversation, insights, demo, common];

/** Every message of one language, keyed by its flat key. */
export const dictionaries = {
  en: Object.assign({}, ...parts.map((p) => p.en)) as Record<string, string>,
  zh: Object.assign({}, ...parts.map((p) => p.zh)) as Record<string, string>,
};
