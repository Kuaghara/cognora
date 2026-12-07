package recite

import (
	_ "embed"
	"strings"
	"sync"
)

//go:embed pinyin_table.txt
var rawPinyinTable string

var (
	pinyinOnce sync.Once
	pinyinMap  map[rune][]string
)

func loadPinyin() {
	m := make(map[rune][]string, 22000)
	for _, line := range strings.Split(rawPinyinTable, "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		sep := strings.IndexByte(line, ':')
		if sep <= 0 || sep+1 >= len(line) {
			continue
		}
		syl := line[:sep]
		for _, r := range line[sep+1:] {
			m[r] = append(m[r], syl)
		}
	}
	pinyinMap = m
}

func lookupPinyin(r rune) []string {
	pinyinOnce.Do(loadPinyin)
	return pinyinMap[r]
}

// nearPhoneme 判断两个汉字是否属于同音字或常见近音字（平翘舌、前后鼻音、l/n）。
func nearPhoneme(a, b rune) bool {
	if g := homophoneGroups[a]; g != 0 && g == homophoneGroups[b] {
		return true
	}
	pa := lookupPinyin(a)
	pb := lookupPinyin(b)
	if len(pa) == 0 || len(pb) == 0 {
		return false
	}
	for _, sa := range pa {
		fa := fuzzyPinyin(sa)
		for _, sb := range pb {
			if sa == sb || fa == fuzzyPinyin(sb) {
				return true
			}
		}
	}
	return false
}

// fuzzyPinyin 归并汉语常见易混声母（zh/z、ch/c、sh/s、l/n）与前后鼻音韵母。
func fuzzyPinyin(syl string) string {
	s := strings.ToLower(strings.TrimSpace(syl))
	switch {
	case strings.HasPrefix(s, "zh"):
		s = "z" + s[2:]
	case strings.HasPrefix(s, "ch"):
		s = "c" + s[2:]
	case strings.HasPrefix(s, "sh"):
		s = "s" + s[2:]
	case strings.HasPrefix(s, "l") && len(s) > 1:
		s = "n" + s[1:]
	}
	switch {
	case strings.HasSuffix(s, "ing"):
		s = s[:len(s)-1]
	case strings.HasSuffix(s, "eng"):
		s = s[:len(s)-1]
	case strings.HasSuffix(s, "ang"):
		s = s[:len(s)-1]
	}
	return s
}

// narrowRune 将全角 ASCII 字母、数字与空白转为半角，避免依赖外部 width 包。
func narrowRune(r rune) rune {
	if r == 0x3000 {
		return ' '
	}
	if r >= 0xFF01 && r <= 0xFF5E {
		return r - 0xFEE0
	}
	return r
}

var commonSimplified = map[rune]rune{
	'國': '国', '學': '学', '習': '习', '書': '书', '讀': '读', '誦': '诵',
	'記': '记', '憶': '忆', '為': '为', '與': '与', '這': '这', '個': '个',
	'們': '们', '來': '来', '時': '时', '間': '间', '後': '后', '發': '发',
	'現': '现', '會': '会', '說': '说', '語': '语', '聽': '听', '寫': '写',
	'認': '认', '識': '识', '題': '题', '應': '应', '該': '该', '還': '还',
	'將': '将', '對': '对', '於': '于', '麼': '么', '沒': '没', '裡': '里',
	'並': '并', '從': '从', '過': '过', '開': '开', '關': '关', '門': '门',
	'問': '问', '實': '实', '際': '际', '義': '义', '無': '无', '數': '数',
	'據': '据', '點': '点', '總': '总', '結': '结', '論': '论', '體': '体',
	'專': '专', '業': '业', '動': '动', '機': '机', '樂': '乐',
}

var homophoneGroups = map[rune]int{
	'在': 1, '再': 1, '載': 1,
	'的': 2, '得': 2, '地': 2, '第': 2,
	'是': 3, '事': 3, '世': 3,
	'以': 4, '已': 4,
	'做': 5, '作': 5,
	'象': 6, '像': 6, '向': 6,
	'他': 7, '她': 7, '它': 7,
	'因': 8, '应': 8,
	'詞': 9, '词': 9, '辞': 9,
	'交': 10, '教': 10,
	'道': 11, '到': 11,
	'知': 12, '之': 12, '只': 12,
	'理': 13, '里': 13, '礼': 13,
	'其': 14, '期': 14, '齐': 14,
	'修': 15, '休': 15,
	'治': 16, '至': 16, '致': 16,
	'平': 17, '凭': 17, '评': 17,
}
