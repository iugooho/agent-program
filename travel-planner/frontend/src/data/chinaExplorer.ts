/**
 * 首页「漫游中国」探索地图的精选内容。
 *
 * 图片随前端静态资源本地发布，不依赖运行时外网图床；景点文字是编辑后的简要资料，
 * 不复制第三方长文。地图底色、资料卡与 AI 行程均以 province 短名为关联键。
 */
export type RegionId =
  'north' | 'northeast' | 'east' | 'central' | 'south' | 'southwest' | 'northwest' | 'gmt'

export interface ExplorerRegion {
  id: RegionId
  name: string
  en: string
  tagline: string
  description: string
  tone: string
  soft: string
}

export interface ExplorerAttraction {
  id: string
  name: string
  en: string
  province: string
  city: string
  regionId: RegionId
  image: string
  tagline: string
  summary: string
  highlights: string[]
  bestSeason: string
  suggestedDays: string
  theme: string
}

export const EXPLORER_REGIONS: ExplorerRegion[] = [
  {
    id: 'north',
    name: '华北',
    en: 'NORTH CHINA',
    tagline: '古都气象 · 山河襟怀',
    description:
      '从紫禁城的中轴秩序到燕山长城的苍劲轮廓，在古都的砖瓦与山脊之间，读懂北方的大气与从容。',
    tone: '#f4c783',
    soft: 'rgba(244, 199, 131, 0.3)'
  },
  {
    id: 'northeast',
    name: '东北',
    en: 'NORTHEAST',
    tagline: '雪原林海 · 北国风光',
    description: '火山口上的湛蓝天池、冰城街角的洋葱穹顶，白山黑水把辽阔与浪漫写得同样浓烈。',
    tone: '#8bd9ef',
    soft: 'rgba(139, 217, 239, 0.28)'
  },
  {
    id: 'east',
    name: '华东',
    en: 'EAST CHINA',
    tagline: '江南烟雨 · 山海雅韵',
    description:
      '一半是西湖的烟柳与黄山的云涛，一半是外滩的万国建筑与灯火，水乡的柔与都会的光在此相遇。',
    tone: '#76e2ce',
    soft: 'rgba(118, 226, 206, 0.28)'
  },
  {
    id: 'central',
    name: '华中',
    en: 'CENTRAL CHINA',
    tagline: '九州腹地 · 山水交响',
    description: '洞庭以南的峰林拔地而起，武陵源的石柱在云雾中若隐若现，像一幅立体的水墨长卷。',
    tone: '#f6b27e',
    soft: 'rgba(246, 178, 126, 0.3)'
  },
  {
    id: 'south',
    name: '华南',
    en: 'SOUTH CHINA',
    tagline: '碧海丹霞 · 岭南风情',
    description:
      '从漓江两岸的喀斯特青峰到北纬十八度的椰风海岸，山水清秀，海风温热，四季都适合出发。',
    tone: '#62ddb2',
    soft: 'rgba(98, 221, 178, 0.27)'
  },
  {
    id: 'southwest',
    name: '西南',
    en: 'SOUTHWEST CHINA',
    tagline: '雪山圣境 · 多彩秘境',
    description:
      '九寨的彩池、拉萨的红山、高原的经幡与峡谷的云，这里收藏着中国最丰富的地貌与最明亮的色彩。',
    tone: '#b1b4ff',
    soft: 'rgba(177, 180, 255, 0.28)'
  },
  {
    id: 'northwest',
    name: '西北',
    en: 'NORTHWEST CHINA',
    tagline: '大漠长河 · 丝路回响',
    description:
      '丹霞的赤色岩层像凝固的彩虹，地下军阵沉默千年。沿着丝绸之路向西，每一寸土地都有回响。',
    tone: '#ffd083',
    soft: 'rgba(255, 208, 131, 0.3)'
  },
  {
    id: 'gmt',
    name: '港澳台',
    en: 'HONG KONG · MACAO · TAIWAN',
    tagline: '璀璨港湾 · 海岛风情',
    description: '维港的天际线、澳门的石阶与牌坊，中西文化在街巷里交融出独一无二的海港气质。',
    tone: '#ffad9e',
    soft: 'rgba(255, 173, 158, 0.28)'
  }
]

export const EXPLORER_ATTRACTIONS: ExplorerAttraction[] = [
  {
    id: 'forbidden-city',
    name: '故宫博物院',
    en: 'THE FORBIDDEN CITY',
    province: '北京',
    city: '北京',
    regionId: 'north',
    image: '/explorer/forbidden-city.jpg',
    tagline: '朱墙金瓦，六百年皇城中轴',
    summary:
      '沿中轴线穿过太和门，金瓦红墙在日光下层层铺开。这里是明清两代的皇家宫殿，也是收藏中华艺术珍品的博物馆，一砖一瓦都写尽东方建筑的秩序与威仪。',
    highlights: ['世界文化遗产', '明清皇宫建筑群'],
    bestSeason: '春秋两季',
    suggestedDays: '1 天',
    theme: '人文历史'
  },
  {
    id: 'great-wall',
    name: '八达岭长城',
    en: 'GREAT WALL · BADALING',
    province: '北京',
    city: '北京',
    regionId: 'north',
    image: '/explorer/great-wall.jpg',
    tagline: '群山之脊，万里长城的壮阔秋色',
    summary:
      '长城随山势起伏，敌楼在层林间一座座延伸到天际。八达岭段城墙雄伟、视野开阔，登高远眺，燕山群峰与古老边墙共同勾勒出最经典的万里长城印象。',
    highlights: ['世界文化遗产', '登高望燕山'],
    bestSeason: '4–5 月 / 9–10 月',
    suggestedDays: '1 天',
    theme: '人文历史'
  },
  {
    id: 'changbai-mountain',
    name: '长白山天池',
    en: 'HEAVEN LAKE',
    province: '吉林',
    city: '延边',
    regionId: 'northeast',
    image: '/explorer/changbai-mountain.jpg',
    tagline: '云海之上的火山蓝宝石',
    summary:
      '火山口积水成湖，群峰环抱一池深邃的蓝。长白山天气多变，云雾散开的刹那，天池像一块被群山托起的蓝宝石，是北国最令人屏息的自然奇观之一。',
    highlights: ['火山口湖', '高山苔原与原始森林'],
    bestSeason: '6–9 月观天池',
    suggestedDays: '2 天',
    theme: '自然秘境'
  },
  {
    id: 'harbin-cathedral',
    name: '圣索菲亚大教堂',
    en: 'SAINT SOPHIA CATHEDRAL',
    province: '黑龙江',
    city: '哈尔滨',
    regionId: 'northeast',
    image: '/explorer/harbin-cathedral.jpg',
    tagline: '红砖与绿穹顶写就的冰城浪漫',
    summary:
      '清水红砖墙托起墨绿色洋葱穹顶，拜占庭式的建筑在哈尔滨街头格外醒目。广场上鸽群起落，白日庄重、入夜温柔，是认识这座冰城多元历史的第一扇窗。',
    highlights: ['拜占庭建筑艺术', '哈尔滨城市地标'],
    bestSeason: '四季皆宜 / 冬季赏雪',
    suggestedDays: '1 天',
    theme: '城市人文'
  },
  {
    id: 'shanghai-bund',
    name: '上海外滩',
    en: 'THE BUND',
    province: '上海',
    city: '上海',
    regionId: 'east',
    image: '/explorer/shanghai-bund.jpg',
    tagline: '一江灯火，半部近代城市史',
    summary:
      '黄浦江西岸的万国建筑博览群与东岸陆家嘴天际线隔江相望。晨起看薄雾中的苏河湾，入夜赏两岸渐次亮起的灯火，一条滨江步道就能读遍上海的过去与未来。',
    highlights: ['万国建筑博览群', '黄浦江两岸夜景'],
    bestSeason: '春秋 / 日暮蓝调时刻',
    suggestedDays: '1 天',
    theme: '城市漫游'
  },
  {
    id: 'west-lake',
    name: '杭州西湖',
    en: 'WEST LAKE',
    province: '浙江',
    city: '杭州',
    regionId: 'east',
    image: '/explorer/west-lake.jpg',
    tagline: '一湖烟水，把江南写进四季',
    summary:
      '湖山相依，塔影、柳岸与长堤晕开成层层水墨。沿苏堤慢行，或在湖边等一场薄雾与晚霞，西湖从来不是一处需要匆忙打卡的风景，而是可以坐下来细品的江南。',
    highlights: ['世界文化景观遗产', '苏堤 · 断桥 · 三潭印月'],
    bestSeason: '3–5 月 / 9–11 月',
    suggestedDays: '1–2 天',
    theme: '诗意山水'
  },
  {
    id: 'huangshan',
    name: '黄山',
    en: 'MOUNT HUANGSHAN',
    province: '安徽',
    city: '黄山',
    regionId: 'east',
    image: '/explorer/huangshan.jpg',
    tagline: '奇松、怪石、云海、温泉、冬雪',
    summary:
      '花岗岩峰林从云海中拔起，迎客松在崖壁上舒展枝臂。这里既有中国山水画里的峰、石、松、云，也有瞬息万变的高山气候，不同天气都能遇见不同气象。',
    highlights: ['世界文化与自然双遗产', '奇松怪石与云海'],
    bestSeason: '春秋 / 冬季赏雾凇云海',
    suggestedDays: '2 天',
    theme: '自然秘境'
  },
  {
    id: 'zhangjiajie',
    name: '张家界武陵源',
    en: 'WULINGYUAN',
    province: '湖南',
    city: '张家界',
    regionId: 'central',
    image: '/explorer/zhangjiajie.jpg',
    tagline: '三千奇峰，云雾深处的峰林奇观',
    summary:
      '石英砂岩峰柱如剑直立，峡谷、溪流与原始森林在其间铺陈。雨后云雾缠绕峰腰，山体在雾中时隐时现，像走进一幅可以呼吸的立体山水画。',
    highlights: ['世界自然遗产', '张家界地貌 · 袁家界 · 金鞭溪'],
    bestSeason: '4–10 月',
    suggestedDays: '2–3 天',
    theme: '自然秘境'
  },
  {
    id: 'guilin-river',
    name: '桂林漓江',
    en: 'LI RIVER',
    province: '广西',
    city: '桂林',
    regionId: 'south',
    image: '/explorer/guilin-river.jpg',
    tagline: '江作青罗带，山如碧玉簪',
    summary:
      '奇峰夹岸，碧水萦回，竹筏与渔舟点缀其间。从桂林顺流至阳朔，九马画山、黄布倒影一路展开，喀斯特山水最经典的模样都收在这段水程里。',
    highlights: ['喀斯特山水', '漓江竹筏 · 阳朔田园'],
    bestSeason: '4–10 月',
    suggestedDays: '2 天',
    theme: '诗意山水'
  },
  {
    id: 'sanya-beach',
    name: '三亚亚龙湾',
    en: 'YALONG BAY',
    province: '海南',
    city: '三亚',
    regionId: 'south',
    image: '/explorer/sanya-beach.jpg',
    tagline: '北纬 18° 的碧海银沙与日落',
    summary:
      '弧形海湾铺开细腻的白沙，近岸海水由浅青过渡到湛蓝。白天在椰影与浪花之间放空，傍晚等夕阳把云层染成橘金色，热带海岛的理想一天不过如此。',
    highlights: ['热带海滨度假', '沙滩漫步与海上日落'],
    bestSeason: '10 月–次年 4 月',
    suggestedDays: '3 天',
    theme: '海岛度假'
  },
  {
    id: 'jiuzhaigou',
    name: '九寨沟',
    en: 'JIUZHAI VALLEY',
    province: '四川',
    city: '阿坝',
    regionId: 'southwest',
    image: '/explorer/jiuzhaigou.jpg',
    tagline: '九寨归来不看水，彩林与海子的童话',
    summary:
      '钙华彩池层层叠叠，五花海的蓝绿在水下枯木与岸边彩林之间流转。飞瀑、雪峰、藏寨与原始森林相依，秋天是它最绚烂的季节，而水的颜色一年四季都不重复。',
    highlights: ['世界自然遗产', '五花海 · 诺日朗瀑布 · 彩林'],
    bestSeason: '9–10 月赏秋',
    suggestedDays: '2 天',
    theme: '自然秘境'
  },
  {
    id: 'potala-palace',
    name: '布达拉宫',
    en: 'POTALA PALACE',
    province: '西藏',
    city: '拉萨',
    regionId: 'southwest',
    image: '/explorer/potala-palace.jpg',
    tagline: '红山之上的雪域宫堡与信仰之光',
    summary:
      '宫堡依红山层层垒砌，白墙、红宫与金顶在高原阳光下庄严夺目。登上漫长的石阶回望拉萨河谷，风马旗与远山让这座世界文化遗产更显辽阔与神圣。',
    highlights: ['世界文化遗产', '红山宫堡建筑群 · 拉萨河谷'],
    bestSeason: '5–10 月',
    suggestedDays: '1 天',
    theme: '人文历史'
  },
  {
    id: 'zhangye-danxia',
    name: '张掖七彩丹霞',
    en: 'ZHANGYE DANXIA',
    province: '甘肃',
    city: '张掖',
    regionId: 'northwest',
    image: '/explorer/zhangye-danxia.jpg',
    tagline: '大地调色盘，亿万年的赤色层理',
    summary:
      '红色砂砾岩经过风与时间雕琢，层理清晰、色彩斑斓。傍晚斜阳把丘陵的纹理照得更加立体，站在观景台向远处望去，像大地打翻了颜料盘，又像凝固的彩色波涛。',
    highlights: ['彩色丘陵与丹霞地貌', '日落观景 · 地质奇观'],
    bestSeason: '6–10 月 / 傍晚日落',
    suggestedDays: '1 天',
    theme: '地质奇观'
  },
  {
    id: 'terracotta-army',
    name: '秦始皇兵马俑',
    en: 'TERRACOTTA ARMY',
    province: '陕西',
    city: '西安',
    regionId: 'northwest',
    image: '/explorer/terracotta-army.jpg',
    tagline: '千人千面，沉睡两千年的地下军团',
    summary:
      '数千件陶俑列阵于地下坑道，发式、神态、甲衣各有不同。它们守护秦始皇陵两千余年，被誉为“世界第八大奇迹”，现场近距离观看的震撼远非照片能够替代。',
    highlights: ['世界文化遗产', '兵马俑一、二、三号坑'],
    bestSeason: '春秋两季',
    suggestedDays: '1 天',
    theme: '人文历史'
  },
  {
    id: 'hong-kong',
    name: '维多利亚港',
    en: 'VICTORIA HARBOUR',
    province: '香港',
    city: '香港',
    regionId: 'gmt',
    image: '/explorer/hong-kong.jpg',
    tagline: '天际线映进海面，日与夜各有盛景',
    summary:
      '港岛摩天楼群与九龙半岛隔海相望，渡轮划过水面，把城市天际线剪成流动的风景。傍晚沿尖沙咀海滨漫步，等维港灯火渐亮，能感受这座城市最璀璨的节奏。',
    highlights: ['维港天际线', '天星小轮 · 尖沙咀海滨'],
    bestSeason: '10 月–次年 3 月',
    suggestedDays: '1 天',
    theme: '城市海岸'
  },
  {
    id: 'macau-st-pauls',
    name: '大三巴牌坊',
    en: "RUINS OF ST. PAUL'S",
    province: '澳门',
    city: '澳门',
    regionId: 'gmt',
    image: '/explorer/macau-st-pauls.jpg',
    tagline: '石壁上的东西方相遇，澳门最鲜明的城市印记',
    summary:
      '圣保禄教堂遗址的前壁巍然伫立，巴洛克式石雕间藏着东方纹样。沿石阶一路向上，再拐进手信街与老巷，葡式碎石路和岭南骑楼会带你读见澳门的融合气质。',
    highlights: ['世界文化遗产', '东西方建筑艺术交融'],
    bestSeason: '秋冬季节',
    suggestedDays: '1 天',
    theme: '人文历史'
  }
]

export function shortProvinceName(name: string): string {
  return name.replace(/(壮族自治区|回族自治区|维吾尔自治区|特别行政区|自治区|省|市)$/u, '')
}

export function regionOf(id: RegionId): ExplorerRegion {
  return EXPLORER_REGIONS.find((item) => item.id === id) ?? EXPLORER_REGIONS[0]
}

/** 将资料卡里选中的景点、时长和偏好整理成进入小风规划会话的完整问题。 */
export function buildExplorerPlanPrompt(
  item: ExplorerAttraction,
  days: string,
  style: string
): string {
  const destination = `${item.province}${item.city === item.province ? '' : item.city}`
  return (
    `我想去${destination}，以「${item.name}」为核心，安排${days}的旅行，偏好「${style}」。` +
    '请结合当地交通、季节特点与体力节奏，推荐顺路景点、餐饮区域和住宿位置，' +
    '帮我生成一份可执行的行程，并标出每天的重点与预约提醒。'
  )
}
