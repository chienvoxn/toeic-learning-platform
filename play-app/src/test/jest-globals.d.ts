declare function describe(name: string, fn: () => void): void;
declare function it(
  name: string,
  fn: () => void | Promise<void>,
  timeout?: number
): void;
declare function afterEach(fn: () => void | Promise<void>): void;
declare const expect: any;
declare const jest: {
  fn: (impl?: (...args: any[]) => any) => any;
  mock: (moduleName: string, factory?: () => any) => void;
};
