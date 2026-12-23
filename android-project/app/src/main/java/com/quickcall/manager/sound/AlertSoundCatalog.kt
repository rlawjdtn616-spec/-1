package com.quickcall.manager.sound

/**
 * 웹 시뮬레이터와 동일한 40종 전문 경보·알림 WAV 카탈로그 (오프라인 내장 에셋).
 * 카테고리 4종 × 10종 = 총 40종, 반복 횟수(1·2·3·5·10·연속) 지원.
 */
data class AlertSoundSpec(
    val id: Int,
    val number: Int,
    val name: String,
    val categoryIndex: Int,
    val category: String,
    val assetPath: String,
    val durationMs: Int,
    val peakFreqHz: Int,
    val sampleFreqs: IntArray
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is AlertSoundSpec && id == other.id)
    override fun hashCode(): Int = id
}

object AlertSoundCatalog {
    const val SYSTEM_DEFAULT_ID = -1

    val CATEGORIES: List<String> = listOf(
        "전자 경보 10종",
        "고속 더블 비프 10종",
        "전문 단타 10종 · 반복 횟수 설정에 최적",
        "프리미엄 전문 경보 10종"
    )

    val REPEAT_OPTIONS: List<Pair<Int, String>> = listOf(
        1 to "1회",
        2 to "2회",
        3 to "3회",
        5 to "5회",
        10 to "10회",
        -1 to "연속"
    )

    val SOUNDS: List<AlertSoundSpec> = listOf(
        AlertSoundSpec(id = 0, number = 1, name = "국가위기센터", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_01.wav", durationMs = 3850, peakFreqHz = 980, sampleFreqs = intArrayOf(70, 820, 60, 820, 820, 820, 810, 820, 60, 820, 820, 820)),
        AlertSoundSpec(id = 1, number = 2, name = "초긴급 상황", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_02.wav", durationMs = 3650, peakFreqHz = 1730, sampleFreqs = intArrayOf(1400, 1410, 1410, 1390, 910, 910, 910, 1420, 1420, 1420, 1420, 920)),
        AlertSoundSpec(id = 2, number = 3, name = "우주선 최후 프로토콜", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_03.wav", durationMs = 4050, peakFreqHz = 2200, sampleFreqs = intArrayOf(2200, 330, 320, 310, 300, 300, 300, 300, 60, 60, 60, 60)),
        AlertSoundSpec(id = 3, number = 4, name = "적기 발견 경보", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_04.wav", durationMs = 3850, peakFreqHz = 1800, sampleFreqs = intArrayOf(1800, 1800, 1800, 1800, 860, 1800, 1800, 1800, 1090, 1160, 1210, 1270)),
        AlertSoundSpec(id = 4, number = 5, name = "미국 경찰차 전자음", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_05.wav", durationMs = 3850, peakFreqHz = 1550, sampleFreqs = intArrayOf(650, 660, 660, 670, 680, 700, 730, 740, 770, 800, 830, 860)),
        AlertSoundSpec(id = 5, number = 6, name = "사이버펑크 도시 긴급경보", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_06.wav", durationMs = 3850, peakFreqHz = 1350, sampleFreqs = intArrayOf(1350, 1250, 60, 60, 60, 60, 60, 60, 60, 60, 60, 60)),
        AlertSoundSpec(id = 6, number = 7, name = "디스토피아 재난경보", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_07.wav", durationMs = 4250, peakFreqHz = 1150, sampleFreqs = intArrayOf(0, 0, 0, 0, 0, 0, 0, 140, 710, 710, 710, 1150)),
        AlertSoundSpec(id = 7, number = 8, name = "미래 경찰차 일렉트릭 사이렌", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_08.wav", durationMs = 3650, peakFreqHz = 2270, sampleFreqs = intArrayOf(530, 590, 970, 1080, 1200, 1320, 1470, 1620, 600, 1340, 1480, 1640)),
        AlertSoundSpec(id = 8, number = 9, name = "순찰 드론 경보", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_09.wav", durationMs = 3850, peakFreqHz = 2920, sampleFreqs = intArrayOf(90, 90, 80, 80, 80, 80, 90, 90, 90, 90, 90, 90)),
        AlertSoundSpec(id = 9, number = 10, name = "통행금지 사이렌", categoryIndex = 0, category = "전자 경보 10종", assetPath = "alert_sounds/alert_10.wav", durationMs = 4450, peakFreqHz = 1050, sampleFreqs = intArrayOf(790, 580, 580, 280, 280, 290, 300, 330, 340, 340, 310, 340)),
        AlertSoundSpec(id = 10, number = 11, name = "전자 더블비프", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_11.wav", durationMs = 3650, peakFreqHz = 1800, sampleFreqs = intArrayOf(1800, 1800, 1800, 1400, 1400, 1400, 1400, 1400, 1400, 1400, 1800, 1800)),
        AlertSoundSpec(id = 11, number = 12, name = "고속 더블 스트로브", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_12.wav", durationMs = 3650, peakFreqHz = 2700, sampleFreqs = intArrayOf(2000, 1990, 1550, 1550, 1550, 1550, 2030, 2040, 1580, 1580, 1580, 1580)),
        AlertSoundSpec(id = 12, number = 13, name = "레이저 더블 펄스", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_13.wav", durationMs = 3650, peakFreqHz = 3110, sampleFreqs = intArrayOf(2870, 2230, 3090, 2070, 1590, 2200, 1800, 1360, 2020, 2730, 2090, 3050)),
        AlertSoundSpec(id = 13, number = 14, name = "멜트다운 트윈톤", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_14.wav", durationMs = 3650, peakFreqHz = 1500, sampleFreqs = intArrayOf(1500, 1500, 1500, 60, 600, 600, 600, 0, 0, 0, 0, 60)),
        AlertSoundSpec(id = 14, number = 15, name = "핵경보 트윈톤", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_15.wav", durationMs = 3650, peakFreqHz = 2700, sampleFreqs = intArrayOf(1350, 1350, 2690, 1000, 1010, 1350, 2690, 1000, 1010, 1350, 2690, 1350)),
        AlertSoundSpec(id = 15, number = 16, name = "사이버 글리치 더블", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_16.wav", durationMs = 3650, peakFreqHz = 2810, sampleFreqs = intArrayOf(2070, 2070, 1040, 1030, 1030, 0, 0, 1890, 2200, 2200, 1100, 1100)),
        AlertSoundSpec(id = 16, number = 17, name = "우주 해치 경보", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_17.wav", durationMs = 3650, peakFreqHz = 1660, sampleFreqs = intArrayOf(1500, 1500, 1500, 1000, 1000, 1000, 0, 0, 0, 1400, 1500, 1500)),
        AlertSoundSpec(id = 17, number = 18, name = "미사일 접근 경보", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_18.wav", durationMs = 3650, peakFreqHz = 3000, sampleFreqs = intArrayOf(3000, 2990, 2400, 2730, 0, 3000, 3000, 2400, 2400, 0, 0, 3000)),
        AlertSoundSpec(id = 18, number = 19, name = "EMP 쇼크 비프", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_19.wav", durationMs = 3650, peakFreqHz = 13730, sampleFreqs = intArrayOf(1000, 1010, 1500, 1520, 1530, 0, 0, 0, 0, 0, 1050, 1060)),
        AlertSoundSpec(id = 19, number = 20, name = "최종 경계 트윈샷", categoryIndex = 1, category = "고속 더블 비프 10종", assetPath = "alert_sounds/alert_20.wav", durationMs = 3650, peakFreqHz = 2560, sampleFreqs = intArrayOf(1200, 1200, 1800, 1810, 1800, 0, 1200, 1220, 1210, 1800, 1830, 1830)),
        AlertSoundSpec(id = 20, number = 21, name = "관제 트리플 탭", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_21.wav", durationMs = 750, peakFreqHz = 2400, sampleFreqs = intArrayOf(2390, 2400, 2400, 0, 2400, 2400, 2400, 0, 2400, 2400, 0, 0)),
        AlertSoundSpec(id = 21, number = 22, name = "마스터 코션 챠임", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_22.wav", durationMs = 850, peakFreqHz = 1320, sampleFreqs = intArrayOf(1320, 1320, 1320, 1320, 1320, 1320, 990, 990, 990, 990, 990, 990)),
        AlertSoundSpec(id = 22, number = 23, name = "SCADA 하이로우 단타", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_23.wav", durationMs = 550, peakFreqHz = 1800, sampleFreqs = intArrayOf(1800, 1800, 1800, 1800, 1200, 1200, 1200, 1200, 0, 0, 0, 0)),
        AlertSoundSpec(id = 23, number = 24, name = "전술 클릭 스태커토", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_24.wav", durationMs = 750, peakFreqHz = 3000, sampleFreqs = intArrayOf(2990, 3000, 0, 0, 0, 3000, 3000, 0, 0, 3000, 3000, 0)),
        AlertSoundSpec(id = 24, number = 25, name = "타워 경적 단타", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_25.wav", durationMs = 800, peakFreqHz = 890, sampleFreqs = intArrayOf(880, 880, 880, 880, 880, 880, 880, 890, 660, 660, 660, 660)),
        AlertSoundSpec(id = 25, number = 26, name = "레이더 락온", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_26.wav", durationMs = 750, peakFreqHz = 2200, sampleFreqs = intArrayOf(1200, 1200, 1200, 0, 1500, 1500, 0, 1800, 1800, 1800, 2200, 2200)),
        AlertSoundSpec(id = 26, number = 27, name = "시스템 페일 버저", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_27.wav", durationMs = 900, peakFreqHz = 220, sampleFreqs = intArrayOf(170, 220, 220, 220, 220, 220, 220, 220, 220, 220, 0, 0)),
        AlertSoundSpec(id = 27, number = 28, name = "코드 레드 트윈샷", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_28.wav", durationMs = 700, peakFreqHz = 2200, sampleFreqs = intArrayOf(2200, 2200, 2200, 0, 1650, 1650, 0, 0, 2200, 2200, 2200, 0)),
        AlertSoundSpec(id = 28, number = 29, name = "코드 V 호출", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_29.wav", durationMs = 1000, peakFreqHz = 1500, sampleFreqs = intArrayOf(1490, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500)),
        AlertSoundSpec(id = 29, number = 30, name = "정밀 싱글 스트라이크", categoryIndex = 2, category = "전문 단타 10종 · 반복 횟수 설정에 최적", assetPath = "alert_sounds/alert_30.wav", durationMs = 650, peakFreqHz = 2000, sampleFreqs = intArrayOf(2000, 60, 60, 60, 60, 0, 0, 0, 0, 0, 0, 0)),
        AlertSoundSpec(id = 30, number = 31, name = "프라임 알파 코드", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_31.wav", durationMs = 1050, peakFreqHz = 1570, sampleFreqs = intArrayOf(1050, 1050, 1050, 1050, 1050, 1320, 1320, 1320, 1320, 1570, 1570, 1570)),
        AlertSoundSpec(id = 31, number = 32, name = "듀얼 톤 크리티컬", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_32.wav", durationMs = 1200, peakFreqHz = 1650, sampleFreqs = intArrayOf(1100, 1100, 1100, 1100, 1100, 1100, 1650, 1650, 1650, 1650, 1650, 1650)),
        AlertSoundSpec(id = 32, number = 33, name = "섹터 브리치", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_33.wav", durationMs = 1050, peakFreqHz = 3000, sampleFreqs = intArrayOf(1490, 1500, 0, 1800, 1800, 0, 2100, 2100, 0, 2400, 0, 0)),
        AlertSoundSpec(id = 33, number = 34, name = "하이드로 소나 경보", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_34.wav", durationMs = 1250, peakFreqHz = 1600, sampleFreqs = intArrayOf(800, 800, 800, 800, 800, 800, 800, 800, 800, 800, 800, 800)),
        AlertSoundSpec(id = 34, number = 35, name = "커맨드 클라리온", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_35.wav", durationMs = 1000, peakFreqHz = 660, sampleFreqs = intArrayOf(460, 520, 520, 520, 520, 520, 520, 520, 520, 520, 520, 520)),
        AlertSoundSpec(id = 35, number = 36, name = "스캔 위협 감지", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_36.wav", durationMs = 1100, peakFreqHz = 3200, sampleFreqs = intArrayOf(410, 800, 1390, 1980, 2550, 3090, 0, 0, 3200, 3200, 0, 3200)),
        AlertSoundSpec(id = 36, number = 37, name = "락다운 프로토콜", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_37.wav", durationMs = 1200, peakFreqHz = 2200, sampleFreqs = intArrayOf(60, 110, 110, 110, 110, 0, 0, 0, 110, 110, 110, 110)),
        AlertSoundSpec(id = 37, number = 38, name = "인터셉트 알림", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_38.wav", durationMs = 900, peakFreqHz = 2600, sampleFreqs = intArrayOf(1980, 2000, 0, 0, 2600, 0, 1980, 2000, 0, 2600, 0, 2000)),
        AlertSoundSpec(id = 38, number = 39, name = "비콘 핑 롱레인지", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_39.wav", durationMs = 1550, peakFreqHz = 1500, sampleFreqs = intArrayOf(1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500, 1500)),
        AlertSoundSpec(id = 39, number = 40, name = "프리미엄 에스컬레이션", categoryIndex = 3, category = "프리미엄 전문 경보 10종", assetPath = "alert_sounds/alert_40.wav", durationMs = 1550, peakFreqHz = 2160, sampleFreqs = intArrayOf(990, 1000, 1000, 1250, 1250, 1250, 1250, 1250, 1210, 1300, 1300, 1630))
    )

    fun findById(id: Int): AlertSoundSpec? = SOUNDS.firstOrNull { it.id == id }

    fun displayName(id: Int): String {
        if (id == SYSTEM_DEFAULT_ID) return "시스템 기본 알림음"
        val spec = findById(id) ?: return "국가위기센터"
        return "${spec.number}. ${spec.name}"
    }

    fun repeatLabel(repeat: Int): String =
        REPEAT_OPTIONS.firstOrNull { it.first == repeat }?.second ?: "${repeat}회"
}
