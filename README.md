<div align="center">

<img src="app/src/main/res/drawable-nodpi/brand_logo.png" alt="Tac_Nav Logo" width="112" />

# Tac_Nav

**완전 오프라인 Android 전술 좌표 · 지도 내비게이션**

[![Release](https://img.shields.io/badge/release-v1.0.0%20LTS-0F766E?style=flat-square)](https://github.com/kjsu1994/tac_nav/releases/tag/v1.0.0-LTS)
[![Platform](https://img.shields.io/badge/platform-Android%2010%2B%20(arm64--v8a)-1F2937?style=flat-square)](#시스템-요구사항)
[![Offline](https://img.shields.io/badge/network-Zero%20INTERNET%20Permission-0369A1?style=flat-square)](#보안-및-오프라인-설계)
[![Map](https://img.shields.io/badge/basemap-World%20z0--6%20%2B%20Korea%20z0--13-334155?style=flat-square)](#지도-데이터-사양)

`INTERNET` 권한 없이 동작하는 Galaxy / Android용 **WGS84 · MGRS 좌표계 기반 오프라인 지도 애플리케이션**입니다.
전세계 기본 2D 벡터 지도(`z0~z6`)와 한반도 전체 상세 2D 벡터 지도(`z0~z13`)를 APK에 기본 내장하여,
설치 직후 외부 파일이나 네트워크 없이 즉시 운용할 수 있습니다.

[배포 다운로드](https://github.com/kjsu1994/tac_nav/releases/tag/v1.0.0-LTS) · [설치 안내](#설치-및-사용) · [지도 제작 도구](#지도-데이터-제작-도구) · [개발 및 빌드](#개발-및-빌드) · [서드파티 고지](THIRD_PARTY_NOTICES.md)

</div>

---

## 목차

1. [개요](#개요)
2. [배포 산출물 (v1.0.0 LTS)](#배포-산출물-v100-lts)
3. [핵심 기능](#핵심-기능)
4. [설치 및 사용](#설치-및-사용)
5. [지도 데이터 사양](#지도-데이터-사양)
6. [좌표 · 방위 · 고도 모델](#좌표--방위--고도-모델)
7. [보안 및 오프라인 설계](#보안-및-오프라인-설계)
8. [지도 데이터 제작 도구](#지도-데이터-제작-도구)
9. [개발 및 빌드](#개발-및-빌드)
10. [검증 및 제한 사항](#검증-및-제한-사항)
11. [라이선스 및 출처](#라이선스-및-출처)

---

## 개요

`Tac_Nav`는 외부 서버, 계정, API 키, WebView 없이 로컬 파일만으로 동작하도록 설계된 오프라인 전술 지도 앱입니다.

- **2계층 기본 내장 벡터 지도**: `MapLibre Native (OpenGL ES)`가 APK 내 비압축 PMTiles 자산(`world` + `korea`)을 복사 없이 직접 읽습니다.
- **즉시 가용한 다국어 표시**: 용량 추가 없이 앱 UI 언어(`한국어` / `English`)와 지도 지명 라벨 언어(6종)를 설정에서 즉시 전환합니다.
- **전술 지형 · POI 렌더링**: 등산/지형(`landuse`), 교량/터널/도로번호, 주요 봉우리(해발고도)·공항(IATA)·병원·항만·역사, 분쟁 경계 등을 로컬 벡터 스타일로 표현합니다.
- **정밀 측위 및 방위 계산**: `GeographicLib` 타원체 계산, `NGA MGRS`, `NOAA WMM2025` 자기편각(JNI)을 내장합니다.

---

## 배포 산출물 (v1.0.0 LTS)

| 파일 | 역할 | 크기 | 검증 (SHA-256) |
|---|---|---:|---|
| **`Tac_Nav-1.0.0-LTS.apk`** | 앱 본체 (전세계 `z0~z6` + 한반도 `z0~z13` 내장, `arm64-v8a`, R8) | `378,137,961 bytes` (`360.6 MiB`) | `f5e27725964102516c8f2be065c0af773deff4c1cc52ca89d96a299a18743ae3` |
| **`Korean_Peninsula_S2_2026_WebP.tacmap`** | 선택형 한반도 최신 위성영상 (`10 m/px`, `z0~z14`, WebP `q=80`) | `1,195,331,896 bytes` (`1.11 GiB`) | `85c3f6e76f8414a2417e9f1daf8db6ad2de311c355fff90baaf8c3eb4658f871` |
| `Korean_Peninsula_S2_2026_WebP.json` | 위성 팩 출처·장면 목록(128 MGRS / 152 장면) 메타데이터 | `samples/` 포함 | — |
| `*.sha256` | APK · 지도팩 무결성 검증용 체크섬 | 각 배포 자산 | — |

> **참고**: `Korean_Peninsula_S2_2026_WebP.tacmap`은 이전 2021년 연간 합성 팩(`ESA_2021_10m`, `1.78 GB`) 대비 **약 33% 작은 용량**으로 2026년 9~11월 최신 10m급 단일/보완 장면(`315,253` 타일)을 제공합니다. 공식 Release 배포본의 APK는 `app/build.gradle.kts`의 현재 구성상 개발 배포용 `debug` 서명키를 사용하므로, 조직 전용 배포 시에는 자체 키스토어로 재서명하는 것을 권장합니다.

![한반도 최신 Sentinel-2 (2026) 위성지도 미리보기](samples/Korean_Peninsula_S2_2026_preview.jpg)

---

## 핵심 기능

| 영역 | 주요 기능 |
|---|---|
| **지도 엔진** | 전세계(`z0~z6`) + 한반도(`z0~z13`) 2계층 합성 PMTiles 렌더링, 외부 `.tacmap` 위성/권역 팩 전환 및 오버레이 투명도·벡터 중첩 제어 |
| **좌표 · 격자** | WGS84 다중 포맷(`DD` / `DDM` / `DMS`) 및 복사, `NGA MGRS` 1~5자리(`10 km ~ 1 m`) 격자·셀 중심·경계 표시, 지도 중심 좌표 패널 |
| **측위 · 방위** | 실시간 GNSS 정확도·경과시간·수신 이상 감지, 저장 위치 캐시 우선 표시(노란 점 + 수신 시각), GPS 기반 북쪽 기준 자동 선택(`NorthResolver`), 진북/도북/자북 보정값(자편각·도편각·G-M 각) 계산, **나침반 활성 시 즉시 기기 방위 연동 지도 회전** |
| **지점 · 궤적 · 측정** | Room v2 스키마 기반 지점 저장(카테고리·메모·반경·홈 지정), 직선거리·방위각·경유선 측정, 포그라운드 전용 이동기록(1/5/10/30초 간격, 공백 구간 분리, 강제 종료 중단 표시), 근접 알림 |
| **오프라인 검색** | 내장 주요 지명(`core_places.json`), 저장 지점, 직접 입력한 MGRS / WGS84 좌표 즉시 검색 |
| **데이터 교환** | 표준 **GeoJSON**, **GPX**, **KML** 반입/반출 (메타데이터 왕복 보존, 평문 파일) |
| **고도 · 가시선 (선택)** | 자체 경량 `.tacdem` v1 파일 반입 시 이중선형 보간 해발고도 및 지구 곡률·대기 굴절(`k=0.133`) 반영 가시선(LOS) 단면 분석 |
| **다국어 · UI** | 앱 UI 언어(`한국어` / `English`), 지도 라벨 언어 6종(`한국어` / `English` / `현지 원문` / `日本語` / `中文(简)` / `Русский`), 주간/야간/시스템 테마, 절전(Eco) 모드, 화면 켜짐 유지, 바텀 시트·모달·토스트 기반 모바일 UX |

---

## 설치 및 사용

### 시스템 요구사항

- **OS**: Android 10 (API 29) 이상
- **아키텍처**: Release 배포본 `arm64-v8a` (디버그 빌드 `arm64-v8a` + `x86_64`)
- **권한**: 정확한 위치(`ACCESS_FINE_LOCATION`, 앱 사용 중 전용), 진동(`VIBRATE`). 백그라운드 위치·서비스·알림 권한 미사용

### 설치 절차

1. [v1.0.0 LTS 릴리즈](https://github.com/kjsu1994/tac_nav/releases/tag/v1.0.0-LTS)에서 **`Tac_Nav-1.0.0-LTS.apk`**를 내려받아 단말에 설치합니다.
2. 앱을 실행하면 **전세계 + 한반도 기본 2D 지도**가 별도 파일 복사 없이 즉시 표시됩니다.
3. 우측 하단 위치 버튼(◎)으로 정확한 위치 권한을 허용하면 저장 위치를 먼저 표시한 뒤, 새 GNSS 좌표를 수신하는 즉시 실시간 추적으로 전환합니다.
4. 나침반 버튼(△)을 켜면 단말 방향 센서에 맞춰 지도가 즉시 회전합니다.
5. *(선택)* 위성영상이 필요한 경우 `Korean_Peninsula_S2_2026_WebP.tacmap`을 단말에 복사한 뒤 **설정 → `.tacmap` 반입**에서 추가합니다. 반입 중에는 원본과 내부 사본이 공존하므로 파일 크기의 **2배 이상 여유 공간**을 권장합니다.

---

## 지도 데이터 사양

### 기본 내장 2D 벡터 지도 (APK 포함)

| 매니페스트 | 범위 (WGS84) | 줌 | 기준 시점 | 용량 |
|---|---|---:|---|---:|
| `world-manifest.json` | `-180 ~ 180°E`, `-85.05 ~ 85.05°N` | `z0 ~ z6` | `2026-12-21` | `45,197,705 bytes` (`43.1 MiB`) |
| `manifest.json` | `124.0 ~ 132.0°E`, `32.0 ~ 43.2°N` | `z0 ~ z13` | `2026-11-09` | `296,502,596 bytes` (`282.8 MiB`) |

- 두 지도는 단일 합성 스타일에서 `world`(초과 시 오버줌) 위에 상세 벡터 또는 반입한 `.tacmap` 위성·권역 팩을 중첩합니다.
- 한글·한자·가나·라틴·키릴 문자를 포함하는 Noto SDF 글리프 전체 범위를 APK에 내장합니다.

### 한반도 최신 위성영상 팩 (`Korean_Peninsula_S2_2026_WebP.tacmap`)

| 항목 | 사양 |
|---|---|
| 원본 | Copernicus **Sentinel-2 L2A** TCI (`10 m/px`, Element 84 Earth Search STAC) |
| 촬영 기간 | **`2026-09-03 ~ 2026-11-30`** (128개 MGRS 타일 · 152개 장면 병합) |
| 범위 | `124.0 ~ 132.0°E`, `32.0 ~ 43.2°N` (남북한·제주·마라도·백령도·울릉도·독도 포함) |
| 타일 구성 | `z0 ~ z14`, `315,253` 타일, **WebP `q=80`** (`Lanczos` 리샘플링 피라미드) |
| 크기 | `1,195,331,896 bytes` (`1.11 GiB`) |
| 품질 기준 | 구름(`eo:cloud_cover`) → 결측(`s2:nodata_pixel_percentage`) → 적설(`s2:snow_ice_percentage`) 우선 선별, 결측 발생 타일 최대 3장 자동 병합 |

> **해상도 및 색감 참고**: Sentinel-2는 `10 m/px` 급(서울 기준 `z14 ≈ 7.6 m/px`)이므로 25~50 cm급 항공 정사영상과 달리 차량·골목길·개별 소형 구조물 판독에는 한계가 있습니다. 또한 타일별 최적 촬영일이 달라 일부 경계에서 계절·색감 차이가 보일 수 있습니다.

### 파일 포맷 규격

- **`.tacmap` (v1)**: ZIP 컨테이너 내에 `manifest.json` + 단일 `PMTiles` 파일 포함. `kind`는 `raster`(PNG/JPEG/WebP) 또는 `protomaps-v4` 벡터 지원. 단일 팩 최대 16 GiB(여유 공간 64 MiB 이상 필요), 날짜변경선 통과 불가, SHA-256 무결성 검사(손상 검출용).
- **`.tacdem` (v1, 앱 전용 경량 포맷)**: 리틀엔디언 48바이트 헤더(`"TACD"`, `version=1`, `west/south/east/north float64`, `cols/rows int32`) + `rows × cols int16` 해발고도(m, `-32768 = nodata`, 최대 512 MB).

---

## 좌표 · 방위 · 고도 모델

- **내부 좌표**: WGS84 위도·경도 `Double` (`GeoJSON` 입출력은 표준 `[lon, lat]` 순서)
- **MGRS**: UTM 범위(`80°S ~ 84°N`) 지원, 축약 표기(구역 미지정) 거부, 1~5자리 정밀도(`10 km ~ 1 m`)
- **거리 · 방위각**: `GeographicLib` WGS84 타원체 계산, 도(°) / `6400 mil` 병기 지원
- **자기편각**: NOAA 공식 Legacy C 구현 + **WMM2025** 계수(JNI 동기화, 유효기간 `2025-01-01 ~ 2029-12-31`)
- **도북 · 도자각**: 해당 UTM 구역 자오선 수렴각(`γ`) 기반 도북 및 `G-M = δ - γ` 계산, GPS 위치 기준 자동 방위 전환
- **고도 주의**: GNSS 고도는 타원체고이며 해발고도로 취급하지 않습니다.

---

## 보안 및 오프라인 설계

- **네트워크 차단**: 최종 APK 매니페스트에서 `INTERNET` 권한 제거 (`tools:node="remove"`). `ACCESS_NETWORK_STATE`는 지도 SDK 상태 조회용으로만 유지됩니다.
- **데이터 격리**: 앱 전용 내부 저장소 사용, Android 백업 및 기기 이전 비활성화, 화면 캡처 차단(`FLAG_SECURE`).
- **전력·수명주기 통제**: 화면 표시 중(포그라운드)에만 GPS·방향 센서·렌더링·이동기록을 수행하며, 홈 이동·앱 전환·화면 꺼짐 시 센서를 해제하고 기록을 안전하게 종료합니다.
- **주의**: 별도 DB 암호화 및 앱 잠금 인증은 포함하지 않으며, 사용자가 반출한 GeoJSON/GPX/KML 파일은 평문입니다.

---

## 지도 데이터 제작 도구

모든 지도 제작 및 변환 스크립트는 **PC(Python 3.12+)**에서만 실행하며, Android 앱은 결과 파일만 오프라인으로 읽습니다.

```powershell
python -m pip install -r tools/requirements-map.txt
python -m unittest discover -s tools -p "test_*.py" -v
```

### 1. 한반도 최신 Sentinel-2 (10m WebP) 팩

```powershell
# 후보 장면 사전 점검 (다운로드 없음)
python tools/build_sentinel2_pack.py --list-only --start 2026-09-01 --end 2026-11-30

# 전체 제작 (다운로드·타일링·피라미드 병렬 처리)
python tools/build_sentinel2_pack.py samples/Korean_Peninsula_S2_2026_WebP.tacmap `
  --start 2026-09-01 --end 2026-11-30 `
  --max-cloud 15 --max-nodata 5 --max-snow 5 --max-scenes-per-tile 3 `
  --quality 80 --workers 6 --encode-workers 6 `
  --name "한반도 최신 Sentinel-2 (2026)"
```

### 2. 국토정보플랫폼(NGII) / 로컬 GeoTIFF 고해상도 항공영상 팩

사용자가 직접 내려받은 GeoTIFF(예: `EPSG:5179`/`5186`/`4326`/`3857`)를 WebP/JPEG `.tacmap`으로 스트리밍 변환합니다.

```powershell
python tools/build_ngii_pack.py path\to\orthophotos samples\NGII_Area_WebP.tacmap `
  --name "관심 구역 항공영상" --format webp --quality 82
```

### 3. 기본 내장 2D 벡터 지도 (Protomaps v4)

```powershell
python tools/build_world_map.py samples/World_OSM_2026_2D_z6.tacmap --pmtiles pmtiles --date 2026-12-21 --maxzoom 6 --write-manifest app/src/main/assets/maps/world-manifest.json
python tools/build_lite_map.py samples/Korean_Peninsula_OSM_2026_2D.tacmap --pmtiles pmtiles --date 2026-11-09
python tools/setup_builtin_map.py --map all
```

### 4. 범용 PMTiles → `.tacmap` 패키징

```powershell
python tools/pack_map.py imagery.pmtiles custom.tacmap `
  --name "지역 위성영상" --resolution 10 `
  --captured "2026-01-01/2026-03-31" `
  --source "Copernicus Sentinel-2" `
  --license "Contains modified Copernicus Sentinel data 2026"
```

---

## 개발 및 빌드

### 요구 도구

- JDK 17, Android SDK 35, Build Tools 35.0.0, NDK `27.0.12077973`, CMake `3.22.1`
- Python 3.12+ (기본 내장 지도 준비 및 검증 스크립트용)
- `local.properties`에 로컬 `sdk.dir` 경로 설정

### 빌드 및 테스트 명령

```powershell
# 기본 내장 PMTiles 준비 및 무결성 검증
python tools/setup_builtin_map.py --map all

# 디버그 빌드 · JVM 단위 테스트 · Lint
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# Release arm64-v8a 최적화 빌드 (R8 + 리소스 축소)
.\gradlew.bat :app:assembleRelease -Parm64Only

# 단말 연결 시 계측 통합 테스트
.\gradlew.bat :app:connectedDebugAndroidTest

# Python 도구 단위 테스트
python -m unittest discover -s tools -p "test_*.py" -v
```

### 주요 소스 구조

```text
app/src/main/java/com/tacnav/
├── Coordinates.kt        # WGS84 · MGRS 파싱/변환 및 GeographicLib 타원체 계산
├── NorthResolver.kt      # GPS 기반 진북/도북/자북 자동 선택 및 WMM2025 캐시
├── MagneticModel.kt      # NOAA WMM2025 JNI 래퍼
├── MapPackStore.kt       # .tacmap 검증 · 반입 · 내장 2계층 지도 관리
├── VectorStyle.kt        # Protomaps v4 전술 스타일 · 6개 언어 라벨 동적 구성
├── MapSurface.kt         # MapLibre Native 렌더링 · 나침반 회전 · 격자/오버레이
├── LocationSensors.kt    # GNSS 수신 이상 감지 · 방위 센서 LPF
├── Database.kt           # Room v2 (Waypoint / Track / TrackPoint, MIGRATION_1_2)
├── GeoJsonExchange.kt    # GeoJSON 반입/반출
├── GpxKmlExchange.kt     # GPX / KML 반입/반출
├── DemStore.kt           # .tacdem v1 고도 샘플링 · 가시선(LOS) 분석
├── OfflineSearch.kt      # 내장 지명 · 저장 지점 · 좌표 직접 검색
├── MeasureGeometry.kt    # 거리 · 방위 · 면적/경유선 계산
├── Settings.kt           # DataStore 영구 설정
└── ui/                   # Theme, Components, MapOverlays, Wgs84AndNorth, Strings, TacIcons
```

---

## 검증 및 제한 사항

- **자동화 테스트 통과 (v1.0.0 LTS)**:
  - JVM 단위 테스트 **46 / 46** 통과 (`CoordinatesTest`, `DataValidationTest`, `FeatureSuiteTest`, `NorthResolverTest`)
  - Python 지도 도구 단위 테스트 **25 / 25** 통과
  - `lintVitalRelease` 및 `R8` 최적화(`arm64-v8a`) 빌드 통과
  - `pmtiles verify` 통과 (`315,253` 타일, `z0~z14`, `130 ms`) 및 전체/주요 도시 타일 육안 검증 완료
- **권장 실기기 점검**: 비행기 모드 재부팅 후 첫 실행, 야외 GNSS 고정·권한 거부 복구, 자기장 간섭, 방위 회전, `.tacmap` 반입/전환, 30분 이상 연속 운용 시 배터리·발열 측정 (세부 항목은 [VALIDATION.md](VALIDATION.md) 참조).
- **데이터 표시 제한**: 지도·목록은 최근 `10,000`개 궤적점만 로드하며, 단일 반출은 최대 `100,000`점 / `10 MB`입니다.
- **미포함 범위**: 3D/Cesium, 자동 길찾기, 실시간 팀 위치 공유, 전술기호 전체 체계, DB 암호화/앱 잠금 인증.

---

## 라이선스 및 출처

- **기본 벡터 지도**: © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors (ODbL) · Natural Earth · [Protomaps](https://docs.protomaps.com/basemaps/downloads)
- **위성영상 팩 (`Korean_Peninsula_S2_2026_WebP.tacmap`)**: Contains modified Copernicus Sentinel data (2026), Sentinel-2 L2A / Element 84 Earth Search
- **글꼴**: Noto SDF Glyphs (SIL OFL 1.1)
- **자기장 모델**: NOAA World Magnetic Model 2025 (WMM2025)
- **전체 오픈소스 고지**: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
