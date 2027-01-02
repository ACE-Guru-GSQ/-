/**
 * 本地静态类型检查用的 @kit 模块最小声明（仅覆盖项目实际使用的成员）。
 * 成员与签名依据 HarmonyOS API 12 官方文档整理；真实编译以 DevEco/命令行工具的 SDK d.ts 为准。
 * 目的：在没有 ArkTS 编译器的环境中，对 service / entryability / core 层做 TypeScript 严格检查，
 * 提前发现内部类型不一致、空值处理、参数个数等问题。
 */
declare module '@kit.CoreVisionKit' {
  import { image } from '@kit.ImageKit';
  export namespace textRecognition {
    function init(): Promise<boolean>;
    function release(): Promise<void>;
    function recognizeText(visionInfo: VisionInfo, configuration?: TextRecognitionConfiguration): Promise<TextRecognitionResult>;
    interface VisionInfo { pixelMap: image.PixelMap; }
    interface TextRecognitionConfiguration { isDirectionDetectionSupported?: boolean; }
    interface TextRecognitionResult { value: string; blocks: TextBlock[]; }
    interface TextBlock { value: string; lines: TextLine[]; }
    interface TextLine { value: string; words: TextWord[]; }
    interface TextWord { value: string; cornerPoints: PixelPoint[]; }
    interface PixelPoint { x: number; y: number; }
  }
}

declare module '@kit.ImageKit' {
  export namespace image {
    enum PixelMapFormat { RGBA_8888 = 3 }
    enum PropertyKey { ORIENTATION = 'Orientation' }
    interface Size { width: number; height: number; }
    interface ImageInfo { size: Size; }
    interface DecodingOptions { editable?: boolean; desiredPixelFormat?: PixelMapFormat; desiredSize?: Size; }
    interface InitializationOptions { size?: Size; pixelFormat?: PixelMapFormat; }
    interface PackingOption { format: string; quality?: number; }
    class PixelMap {
      getImageInfo(): Promise<ImageInfo>;
      getPixelBytesNumber(): number;
      readPixelsToBuffer(dst: ArrayBuffer): Promise<void>;
      scale(x: number, y: number): Promise<void>;
      rotate(degrees: number): Promise<void>;
      flip(horizontal: boolean, vertical: boolean): Promise<void>;
      release(): Promise<void>;
    }
    class ImageSource {
      getImageProperty(key: PropertyKey): Promise<string>;
      getImageInfo(): Promise<ImageInfo>;
      createPixelMap(options?: DecodingOptions): Promise<PixelMap>;
      release(): Promise<void>;
    }
    class ImagePacker {
      packToData(source: PixelMap, options: PackingOption): Promise<ArrayBuffer>;
      release(): Promise<void>;
    }
    function createImageSource(src: number | string | ArrayBuffer): ImageSource;
    function createPixelMap(colors: ArrayBuffer, options: InitializationOptions): PixelMap;
    function createImagePacker(): ImagePacker;
  }
}

declare module '@kit.CoreFileKit' {
  import { common } from '@kit.AbilityKit';
  export namespace fileIo {
    enum OpenMode { READ_ONLY = 0o2, WRITE_ONLY = 0o1, READ_WRITE = 0o7, CREATE = 0o100, TRUNC = 0o1000 }
    interface File { fd: number; }
    interface Stat { size: number; }
    interface ReadOptions { offset?: number; length?: number; }
    interface WriteOptions { offset?: number; length?: number; }
    interface ListFileOptions { recursion?: boolean; }
    function open(path: string, mode?: number): Promise<File>;
    function close(fd: number): Promise<void>;
    function stat(fd: number): Promise<Stat>;
    function read(fd: number, buffer: ArrayBuffer, options?: ReadOptions): Promise<number>;
    function write(fd: number, buffer: ArrayBuffer | string, options?: WriteOptions): Promise<number>;
    function accessSync(path: string): boolean;
    function mkdirSync(path: string, recursion?: boolean): void;
    function rmdirSync(path: string): void;
    function unlink(path: string): Promise<void>;
    function listFile(path: string, options?: ListFileOptions): Promise<string[]>;
  }
  export namespace picker {
    interface DocumentSaveOptions { newFileNames?: string[]; defaultFilePath?: string; fileSuffixChoices?: string[]; }
    class DocumentViewPicker {
      constructor(context?: common.Context);
      save(options?: DocumentSaveOptions): Promise<string[]>;
    }
  }
}

declare module '@kit.PerformanceAnalysisKit' {
  export namespace hilog {
    function debug(domain: number, tag: string, format: string, ...args: Object[]): void;
    function info(domain: number, tag: string, format: string, ...args: Object[]): void;
    function warn(domain: number, tag: string, format: string, ...args: Object[]): void;
    function error(domain: number, tag: string, format: string, ...args: Object[]): void;
    function fatal(domain: number, tag: string, format: string, ...args: Object[]): void;
  }
}

declare module '@kit.BasicServicesKit' {
  export interface BusinessError extends Error { code: number; }
}

declare module '@kit.AbilityKit' {
  export namespace common {
    interface Context { filesDir: string; }
    interface UIAbilityContext extends Context { config: Configuration; getApplicationContext(): ApplicationContext; }
    interface ApplicationContext { setColorMode(colorMode: ConfigurationConstant.ColorMode): void; }
  }
  export interface Want { parameters?: Record<string, Object>; }
  export interface Configuration { colorMode?: ConfigurationConstant.ColorMode; }
  export namespace ConfigurationConstant {
    enum ColorMode { COLOR_MODE_NOT_SET = -1, COLOR_MODE_DARK = 0, COLOR_MODE_LIGHT = 1 }
  }
  export class UIAbility {
    context: common.UIAbilityContext;
    onCreate(want: Want, launchParam: AbilityConstant.LaunchParam): void;
    onWindowStageCreate(windowStage: window.WindowStage): void;
    onConfigurationUpdate(newConfig: Configuration): void;
    onDestroy(): void;
  }
  export namespace AbilityConstant {
    interface LaunchParam { launchReason?: string; }
  }
}

declare module '@kit.ArkTS' {
  export namespace util {
    function generateRandomUUID(entropyCache?: boolean): string;
    interface TextDecoder { decodeToString(input: Uint8Array, options?: Object): string; }
    interface TextEncoder { encodeInto(input: string, options?: Object): Uint8Array; }
    interface TextDecoderStatic { create(encoding?: string, options?: Object): TextDecoder; }
    interface TextEncoderStatic { create(encoding?: string, options?: Object): TextEncoder; }
    const TextDecoder: TextDecoderStatic;
    const TextEncoder: TextEncoderStatic;
  }
}

declare module '@kit.MediaLibraryKit' {
  export namespace photoAccessHelper {
    enum PhotoViewMIMETypes { IMAGE_TYPE = 'image/*' }
    interface PhotoSelectOptions { MIMEType?: PhotoViewMIMETypes; maxSelectNumber?: number; }
    interface PhotoSelectResult { photoUris: string[]; }
    class PhotoViewPicker {
      select(options?: PhotoSelectOptions): Promise<PhotoSelectResult>;
    }
  }
}

declare module '@kit.ArkData' {
  export namespace preferences {
    function getPreferences(context: unknown, name: string): Promise<Object>;
  }
}

declare module '@kit.ArkUI' {
  import { BusinessError } from '@kit.BasicServicesKit';
  export namespace window {
    interface WindowStage {
      loadContent(path: string, callback: (err: BusinessError) => void): void;
    }
  }
  export namespace router {
    interface RouterOptions { url: string; params?: Object; }
    function back(options?: RouterOptions): void;
    function pushUrl(options: RouterOptions): Promise<void>;
    function replaceUrl(options: RouterOptions): Promise<void>;
    function getParams(): Object;
  }
  export namespace promptAction {
    interface ShowToastOptions { message: string | Resource; duration?: number; bottom?: string | number; }
    interface Button { text: string | Resource; color: string | number | Resource; }
    /** 列表选择菜单（API 12）：最多 6 个按钮，按元组声明 */
    interface ActionMenuOptions { title: string | Resource; buttons: [Button, Button?, Button?, Button?, Button?, Button?]; }
    interface ActionMenuSuccessResponse { index: number; }
    function showToast(options: ShowToastOptions): void;
    function showActionMenu(options: ActionMenuOptions): Promise<ActionMenuSuccessResponse>;
  }
}

declare module '@kit.CameraKit' {
  import { common } from '@kit.AbilityKit';
  export namespace camera {
    enum CameraPosition { CAMERA_POSITION_BACK = 1, CAMERA_POSITION_FRONT = 0 }
  }
  export namespace cameraPicker {
    interface PickerProfile { cameraPosition?: camera.CameraPosition; saveUri?: string; }
    enum PickerMediaType { PHOTO = 'photo', VIDEO = 'video' }
    interface PickerResult { resultCode?: number; resultUri?: string; }
    function pick(context: common.Context, mediaTypes: PickerMediaType[], profile?: PickerProfile): Promise<PickerResult>;
  }
}
