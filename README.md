# M4030 OTG 인쇄

Samsung ProXpress M4030ND용 안드로이드 USB OTG 인쇄 앱입니다. PDF 파일이나 사진을 300dpi PCL5 흑백 래스터로 바꿔 USB로 직접 보냅니다.
인쇄 작업의 시작과 끝에 PJL UEL/EOJ를 넣어 프린터가 작업 종료를 확실히 인식하게 했습니다(첫 페이지 무한 인쇄 방지).

## 빌드
- GitHub에 올리면 Actions가 자동으로 빌드해서 Releases에 OtgPrint.apk를 올립니다.
- 또는 Android Studio에서 이 폴더를 열고 Build > Build APK를 실행합니다.

## 기능
PDF/사진 다중 선택, 공유 메뉴로 받기, 페이지 범위, 부수, 양면, 사진 모드(디더링), 진하게, 인쇄 중지, 프린터 리셋 명령 보내기
