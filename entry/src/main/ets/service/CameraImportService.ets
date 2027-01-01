/**
 * 相机拍照导入：调用系统相机拍照（cameraPicker 系统界面）。
 * 同样不需要 CAMERA 权限（系统相机代为拍摄），完全离线。
 */
import { camera, cameraPicker } from '@kit.CameraKit';
import { common } from '@kit.AbilityKit';

export class CameraImportService {
  /** 拍一张照片，返回临时 URI；用户取消返回空串 */
  static async takePhoto(context: common.UIAbilityContext): Promise<string> {
    const profile: cameraPicker.PickerProfile = {
      cameraPosition: camera.CameraPosition.CAMERA_POSITION_BACK
    };
    const mediaTypes: cameraPicker.PickerMediaType[] = [cameraPicker.PickerMediaType.PHOTO];
    const result: cameraPicker.PickerResult = await cameraPicker.pick(context, mediaTypes, profile);
    if (result.resultCode === 0 && result.resultUri && result.resultUri.length > 0) {
      return result.resultUri;
    }
    return '';
  }
}
