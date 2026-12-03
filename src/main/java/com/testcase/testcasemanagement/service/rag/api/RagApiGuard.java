package com.testcase.testcasemanagement.service.rag.api;

import com.testcase.testcasemanagement.exception.RagDisabledException;
import com.testcase.testcasemanagement.exception.RagVectorWriteDisabledException;
import com.testcase.testcasemanagement.service.SystemSettingService;

/**
 * ICT-521: RAG 사용 여부와 벡터 쓰기 허용 여부를 시스템 설정에서 읽어 판정한다. RagServiceImpl 에서 옮겨 왔다.
 *
 * <p>설정은 호출할 때마다 읽는다. 관리자가 설정을 바꾸면 다음 호출부터 바로 반영된다.
 */
public class RagApiGuard {

  private final SystemSettingService systemSettingService;

  public RagApiGuard(SystemSettingService systemSettingService) {
    this.systemSettingService = systemSettingService;
  }

  public void checkRagEnabled() {
    if (!systemSettingService.getBooleanSetting(RagDisabledException.SETTING_KEY, true)) {
      throw new RagDisabledException();
    }
  }

  /**
   * 벡터 쓰기가 켜져 있는지 본다.
   *
   * <p>질의는 이 설정과 무관하게 계속 된다. 이미 색인된 자료로 답하는 데에는 새 벡터가 필요하지 않기 때문이다.
   */
  public boolean isVectorWriteEnabled() {
    return systemSettingService.getBooleanSetting(
        RagVectorWriteDisabledException.SETTING_KEY, true);
  }

  /** 사용자가 직접 누른 쓰기 작업에서 쓴다. 왜 거부됐는지 화면에 알려야 하므로 예외로 막는다. */
  public void checkVectorWriteEnabled() {
    if (!isVectorWriteEnabled()) {
      throw new RagVectorWriteDisabledException();
    }
  }
}
