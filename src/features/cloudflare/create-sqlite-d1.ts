import { type Database, type SQLQueryBindings } from 'bun:sqlite';
import type { D1Database, D1PreparedStatement } from './d1-types.ts';

/* D1's statement API over bun:sqlite: one SQL adapter serves the Worker, the
   local runtime and the tests. Bun only, never imported by the Worker. */
export const createSqliteD1 = (db: Database): D1Database => {
  const queries = new WeakMap<D1PreparedStatement, () => { readonly meta: { readonly changes: number } }>();
  const statement = (sql: string, values: readonly SQLQueryBindings[]): D1PreparedStatement => {
    const run = () => ({ meta: { changes: db.query(sql).run(...values).changes } });
    const prepared: D1PreparedStatement = {
      bind: (...next) => statement(sql, next),
      first: async <Row,>() => db.query<Row, SQLQueryBindings[]>(sql).get(...values),
      run: async () => run(),
      all: async <Row,>() => ({ results: db.query<Row, SQLQueryBindings[]>(sql).all(...values) }),
    };
    queries.set(prepared, run);
    return prepared;
  };
  return {
    prepare: (sql) => statement(sql, []),
    batch: async (statements) =>
      db.transaction(() => statements.map((one) => queries.get(one)?.() ?? { meta: { changes: 0 } }))(),
  };
};
