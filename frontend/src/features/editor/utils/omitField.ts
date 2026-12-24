export function omitField<T extends object>(value: T, key: keyof T): T {
  const next: T = { ...value };
  Reflect.deleteProperty(next, key);
  return next;
}
