/**
 * 本地 OCR 服务。
 *
 * 使用 HarmonyOS 系统端侧文字识别能力（@kit.CoreVisionKit textRecognition），
 * 该能力由系统服务在设备本地执行 —— 应用不申请网络权限、不发起任何联网请求。
 *
 * 引擎生命周期（官方文档要求，API 12+）：
 *  - recognizeText 之前必须先 init()，否则返回 1001400001（识别失败）；
 *  - 用完后 release() 释放引擎（应用退出时在 EntryAbility.onDestroy 中调用）。
 *
 * 结果解析统一交给纯 TS 模块 OcrResultNormalizer（可被 Node 单元测试覆盖）：
 * 官方结构为 blocks[].lines[].words[].cornerPoints，坐标只存在于词级；
 * 无坐标时诚实降级（degraded=true），不伪造结构。
 */
import { textRecognition } from '@kit.CoreVisionKit';
import { image } from '@kit.ImageKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { OcrResultNormalizer } from '../core/ocr/OcrResultNormalizer';
import type { OcrPageResult } from '../core/model/Types';

const TAG: string = 'OITX.OCR';

export class OcrService {
  private static engineReady: boolean = false;
  private static initPromise: Promise<boolean> | null = null;

  /** 确保引擎已初始化（并发调用共享同一次 init） */
  static async ensureInitialized(): Promise<boolean> {
    if (OcrService.engineReady) {
      return true;
    }
    if (OcrService.initPromise === null) {
      OcrService.initPromise = OcrService.doInit();
    }
    return OcrService.initPromise;
  }

  private static async doInit(): Promise<boolean> {
    try {
      const ok = await textRecognition.init();
      OcrService.engineReady = ok;
      hilog.info(0x0100, TAG, 'textRecognition init result: ' + ok);
      return ok;
    } catch (e) {
      const err = e as BusinessError;
      hilog.error(0x0100, TAG, `textRecognition init failed, code=${err.code}, message=${err.message}`);
      OcrService.engineReady = false;
      return false;
    } finally {
      OcrService.initPromise = null;
    }
  }

  /** 释放识别引擎（幂等；应用退出时调用） */
  static async releaseEngine(): Promise<void> {
    if (!OcrService.engineReady) {
      return;
    }
    try {
      await textRecognition.release();
    } catch (e) {
      const err = e as BusinessError;
      hilog.warn(0x0100, TAG, `textRecognition release failed, code=${err.code}, message=${err.message}`);
    } finally {
      OcrService.engineReady = false;
    }
  }

  /** 是否支持在当前设备运行（Vision Kit 不支持模拟器，由系统在 init 阶段返回） */
  static async isAvailable(): Promise<boolean> {
    return OcrService.ensureInitialized();
  }

  /**
   * 识别一张图。输入为预处理后的 RGBA_8888 PixelMap（识别完成前调用方不得释放）。
   * 输出统一为带坐标的文本段列表（坐标缺失时 degraded=true）。
   */
  static async recognize(pm: image.PixelMap): Promise<OcrPageResult> {
    const info = await pm.getImageInfo();
    const pageWidth = info.size.width;
    const pageHeight = info.size.height;

    const ready = await OcrService.ensureInitialized();
    if (!ready) {
      throw new Error('系统文字识别引擎初始化失败。请确认设备支持端侧文字识别（Vision Kit），或稍后重试。（应用为完全离线模式，不会尝试联网识别）');
    }

    const visionInfo: textRecognition.VisionInfo = { pixelMap: pm };
    let data: textRecognition.TextRecognitionResult;
    try {
      data = await textRecognition.recognizeText(visionInfo);
    } catch (e) {
      const err = e as BusinessError;
      hilog.error(0x0100, TAG, `recognizeText failed, code=${err.code}, message=${err.message}`);
      if (err.code === 1001400001) {
        // 引擎状态异常：重置就绪标记，下一次调用重新 init
        OcrService.engineReady = false;
        throw new Error('系统文字识别失败（引擎状态异常），已自动重置，请重试。');
      }
      throw new Error('系统文字识别服务不可用。请确认设备支持端侧文字识别，或稍后重试。（应用为完全离线模式，不会尝试联网识别）');
    }

    const result = OcrResultNormalizer.normalize(data, pageWidth, pageHeight);
    hilog.info(0x0100, TAG, `recognized ${result.items.length} items, degraded=${result.degraded}`);
    return result;
  }
}
