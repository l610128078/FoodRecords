"""Curated food-storage reminder data, not a product expiry database.

Source URLs and original interval/condition recorded in each row or shared
helper. All facts were checked against government food safety/consumer guidance
on 2026-12-26. Maintain ids across revisions; revise facts and bump dataset_version
rather than silently changing a published snapshot.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

VERSION = "2026-12-26.1"
UPDATED_DATE = "2026-12-26"
DISCLAIMER = (
    "本目录仅提供一般食材的储存和食用计划参考，不是检测结果、保质期或食用安全保证。"
    "包装上的保质期、开封后说明和储存要求优先。必须确认食材品种、生熟、开封状态、"
    "实际购买/制作/开封/冷冻时间和全程温度；时间从对应事件开始，不从扫码时重新计算。"
    "易腐食材应尽快冷藏（≤4℃）或冷冻（≤-18℃），常温放置超过2小时（环境超过32℃时1小时）"
    "或冷链情况不明，不要依赖日期估计继续食用。即使未到参考日也可能不安全；"
    "如有变质迹象或存放情况不明，应丢弃，不要通过品尝判断。冷冻时间只表示品质参考。"
    "中国监管提示生肉、鱼当天食用更稳妥，剩菜及时冷藏并最好24小时内食用。"
    "数值0表示当日尽快，1天表示不超过24小时；不是保证能安全存放到某个日期。"
)

COLD = "https://www.foodsafety.gov/food-safety-charts/cold-food-storage-charts"
FDA = "https://www.fda.gov/media/101389/download#page=4"
FDA_FRUIT = "https://www.fda.gov/food/consumers/how-cut-food-waste-and-maintain-food-safety"
HUNAN = "https://amr.hunan.gov.cn/amr/ztx/cjxxx/202301/t20230112_29181112.html"
HUNAN_2020 = "https://amr.hunan.gov.cn/amr/ztx/cjxxx/202004/t20200401_11868616.html"
BEIJING = "https://scjgj.beijing.gov.cn/zwxx/scjgdt/202602/t20260218_4525227.html"
HUBEI = "https://wjw.hubei.gov.cn/bmdt/jkhb/spyy/202201/t20220127_3983439.shtml"
HUBEI_CUT = "https://wjw.hubei.gov.cn/bmdt/jkhb/spyy/202112/t20211230_3938347.shtml"
SHANGHAI_EGG = "https://www.shanghai.gov.cn/nw17239/20250207/84ab66f27d9d4a1aa4926ba824ab115c.html"
TINGHU_MILK = "https://www.tinghu.gov.cn/art/2022/7/18/art_31891_3880800.html"
SAMR_TOFU = "https://www.gov.cn/xinwen/2018-07/17/5307018/files/b57a25c52e0d47e9ab7dd06f4e3d74c6.pdf#page=47"
SAMR_OIL = "https://www.samr.gov.cn/spcjs/yjjl/art/2021/art_a1e831ea796445ab9cae43c48bdfa31b.html"
HAMI_OIL = "https://www.hami.gov.cn/hami/c120182/202512/6654ab6e89134f23bb6fc5e91061e39f.shtml"
SH_RICE = "https://nyncw.sh.gov.cn/ncpaqbwbd/20240716/73e77e4be1f449ce851fc4798a828b1f.html"
SH_VEG = "https://nyncw.sh.gov.cn/tpxw/20240208/6b8742f61f7746bb9fe55fdafb234be7.html"
ZHIFU_MUSHROOM = "https://www.zhifu.gov.cn/art/2022/11/10/art_15564_2930236.html"
QD_GRAIN = "https://www.qingdao.gov.cn/ywdt/gggs/202010/t20201012_288217.shtml"
USDA_DAIRY = "https://ask.fsis.usda.gov/article/How-long-can-you-keep-dairy-products-like-yogurt-milk-and-cheese-in-the-refrigerator"

CHILLED = "≤4℃（持续冷藏）"
FROZEN = "≤-18℃（持续冷冻）"
COOL = "室内阴凉、通风处（不适用高温环境）"
DRY = "阴凉、避光、干燥、通风处"
RAW = "新鲜生食；购买后立即密封冷藏，生熟分开"
RAW_NOTE = "参考从新鲜购买时起；中国监管建议生肉、鱼当天食用，不当日食用宜分装冷冻，实际冷链或新鲜度不明时不要延后。"
SEA = "正规购买的新鲜生水产，立即密封冷藏；非活体水产、非即食生食"
SEA_NOTE = "参考仅适用于新鲜、全程冷藏的生水产；当天烹调更稳妥。不用于生食、来源不明或已解冻久放的水产。"
LEFT = "当餐未吃完、卫生分装，制作后2小时内降温冷藏"
LEFT_NOTE = "以制作时间起算；参考24小时内，食用前充分加热；已在室温久放或疑似变质不要食用。"
LEAF = "新鲜完整生叶菜，摘去损伤部分、吸去表面水分后包好冷藏，避免挤压"
LEAF_NOTE = "绿叶菜类消费提示，非单一品种实验结果；尽快食用，腐坏时丢弃。"
BERRY = "新鲜完整，单独放入洁净容器冷藏，避免潮湿、挤压"
BERRY_NOTE = "浆果类消费提示，购买后24小时内优先食用；已破损、霉变或不新鲜应处理并缩短时间。"
COOL_VEG = "新鲜完整生蔬菜，透气包装，未切开"
COOL_VEG_NOTE = "参考家庭阴凉处存放；天气炎热、潮湿或已切开不能按此范围。"
BREAD = "新鲜熟制、无肉馅或奶油，密封冷藏；包装产品按标签"
BREAD_NOTE = "参考熟制主食消费提示；以制作/购买实际时间起算，超过2天宜在新鲜时分装冷冻。"
OPENED = "包装完好且标签允许开封后冷藏，开封即密封冷藏"
OPEN_NOTE = "参考从首次开封起算，不得超过制造商标注的期限和储存要求。"
GRAIN_NOTE = "仅作为购买量/库存检查的计划提醒，不是干粮保质期；标签优先，受潮发霉、虫蛀或异味勿食。"
OIL_NOTE = "开封后参考用完时间，按开封日计算；标签优先。密封避光远离灶台，出现异味或变质勿食。"

ENTRIES = []


def add(id, name, aliases, category, storage, temperature, condition, low, high, evidence, notes):
    ENTRIES.append(dict(id=id, name=name, aliases=aliases, category=category,
                        storage_method=storage, temperature=temperature, conditions=condition,
                        min_days=low, max_days=high, suggested_days=low,
                        evidence_url=evidence, notes=notes))


def chilled(id,name,aliases,category,condition,lo,hi,source,notes):
    add(id,name,aliases,category,"refrigerated",CHILLED,condition,lo,hi,source,notes)


def frozen(id,name,aliases,category,condition,months_low,months_high,source,notes=""):
    # Calendar months vary. Day conversion is intentionally rounded down using
    # 28 days/month. These are quality windows, not safety or thawed-life limits.
    explanation = f"来源品质参考{months_low}–{months_high}个月；以每月28天保守换算。"
    add(id,name,aliases,category,"frozen",FROZEN,condition,months_low*28,months_high*28,
        source,"仅品质参考，不保证食用安全。"+explanation+
        "以冷冻开始时间起算，必须持续保持冷冻；解冻后重新确认食材状态与冷藏时间。"+notes)


def pantry(id,name,aliases,category,condition,lo,hi,source,notes,temperature=DRY):
    add(id,name,aliases,category,"room_temperature",temperature,condition,lo,hi,source,notes)

# FoodSafety.gov official cold food storage chart: category-specific numerical
# ranges. Raw meat notes also reference the more conservative Hunan advice.
for id,name,aliases in (
    ("beef-cut","鲜牛肉（整块或牛排）",["牛肉","牛排","牛里脊","牛腱"]),
    ("pork-cut","鲜猪肉（整块或猪排）",["猪肉","五花肉","猪里脊","排骨"]),
    ("lamb-cut","鲜羊肉（整块或羊排）",["羊肉","羊排","羊腿肉"]),
):
    chilled(id+"-refrigerated",name,aliases,"肉类",RAW,3,5,COLD,RAW_NOTE+"不适用于绞肉、内脏。")
    frozen(id+"-frozen",name,aliases,"肉类","新鲜生整块肉，分份密封后及时冷冻",4,12,COLD)

for id,name,aliases in (
    ("ground-meat","生混合肉馅（未确定品种）",["肉馅","绞肉"]),
    ("ground-pork","生猪肉馅",["猪肉馅","绞猪肉"]),
    ("ground-beef","生牛肉馅",["牛肉馅","绞牛肉"]),
    ("ground-chicken","生禽肉馅",["鸡肉馅","绞鸡肉","禽肉馅"]),
    ("ground-lamb","生羊肉馅",["羊肉馅","绞羊肉"]),
):
    chilled(id+"-refrigerated",name,aliases,"肉类",RAW+"；绞肉",1,2,COLD,RAW_NOTE)
    frozen(id+"-frozen",name,aliases,"肉类","新鲜生绞肉，分份密封后及时冷冻",3,4,COLD)

chilled("chicken-whole-refrigerated","生鸡（整只）",["整鸡","生鸡","鸡肉"],"肉类",
        RAW+"；整只鸡",1,2,COLD,RAW_NOTE)
chilled("chicken-piece-refrigerated","生鸡肉（切块）",["鸡腿","鸡胸肉","鸡翅","鸡块","鸡肉"],"肉类",
        RAW+"；鸡肉切块",1,2,COLD,RAW_NOTE)
frozen("chicken-whole-frozen","生鸡（整只）",["整鸡","鸡肉"],"肉类","新鲜整鸡，分装密封冷冻",12,12,COLD)
frozen("chicken-piece-frozen","生鸡肉（切块）",["鸡腿","鸡胸肉","鸡翅","鸡块"],"肉类","新鲜鸡肉切块、分装密封冷冻",9,9,COLD)
chilled("turkey-refrigerated","生火鸡",["火鸡肉","火鸡腿"],"肉类",RAW,1,2,COLD,RAW_NOTE)
chilled("offal-refrigerated","生畜禽内脏",["猪肝","牛肝","鸡胗","鸡肝","猪腰","牛心"],"肉类",
        RAW+"；新鲜未经加工内脏",1,2,FDA,RAW_NOTE)
frozen("offal-frozen","生畜禽内脏",["猪肝","牛肝","鸡胗","鸡肝","猪腰","牛心"],"肉类",
       "新鲜生内脏，分份密封冷冻",3,4,FDA)
chilled("raw-sausage-refrigerated","生香肠（需煮熟）",["生肉肠","生香肠"],"肉类",RAW+"；新鲜生香肠",1,2,COLD,RAW_NOTE)
frozen("raw-sausage-frozen","生香肠（需煮熟）",["生肉肠","生香肠"],"肉类","新鲜生香肠，分装密封冷冻",1,2,COLD)
chilled("bacon-refrigerated","培根（需冷藏）",["培根","烟熏培根"],"肉类",
        "正规商购、标签要求冷藏的培根；密封保存",7,7,COLD,OPEN_NOTE+"非自制腊肉或来源不明制品。")
frozen("bacon-frozen","培根（需冷藏）",["培根","烟熏培根"],"肉类","按标签允许、及时密封冷冻",1,1,COLD)
chilled("hotdog-open-refrigerated","热狗肠（已开封）",["热狗肠","热狗","即食热狗肠"],"肉类",
        OPENED+"；正规商购已熟制热狗肠",7,7,COLD,OPEN_NOTE)
chilled("deli-open-refrigerated","熟切片午餐肉（已开封）",["午餐肉片","熟肉片","熟火腿片"],"肉类",
        OPENED+"；熟食店切片或打开包装的冷藏熟肉",3,5,COLD,OPEN_NOTE+"罐头、干腊肉不适用。")
chilled("sausage-cooked-refrigerated","全熟香肠（需冷藏）",["熟香肠","熟肉肠"],"肉类",
        "正规商购全熟冷藏型，密封冷藏；标签优先",7,7,COLD,OPEN_NOTE)
chilled("ham-raw-refrigerated","新鲜火腿肉（未腌制生肉）",["生火腿肉"],"肉类",RAW+"；非腌制鲜火腿",3,5,COLD,RAW_NOTE)
chilled("ham-canned-open-refrigerated","常温型火腿罐头（已开封）",["火腿罐头","开封火腿罐头"],"罐头食品",
        "正规商购原可常温保存的罐头；开罐后装洁净容器冷藏",3,4,COLD,OPEN_NOTE)

# FDA refrigerator chart has narrower raw seafood intervals than other current
# US chart rows; use narrower time window, not the longer 3–5 days for shrimp.
for id,name,aliases in (
    ("fatty-fish","新鲜脂肪较多的鱼（生）",["三文鱼","鲑鱼","金枪鱼","鲭鱼","鲶鱼"]),
    ("lean-fish","新鲜瘦鱼（生）",["鳕鱼","比目鱼","鲽鱼","鲽"]),
    ("pollock-fish","新鲜明太鱼（生）",["明太鱼","狭鳕"]),
):
    chilled(id+"-refrigerated",name,aliases,"海鲜",SEA,1,2,FDA,SEA_NOTE)
frozen("fatty-fish-frozen","新鲜脂肪较多的鱼（生）",["三文鱼","鲑鱼","金枪鱼","鲭鱼","鲶鱼"],"海鲜",
       "新鲜生鱼、非即食，及时分装密封冷冻",2,3,COLD)
frozen("lean-fish-frozen","新鲜瘦鱼（生）",["鳕鱼","比目鱼","鲽鱼"],"海鲜",
       "新鲜生鱼、非即食，及时分装密封冷冻",6,8,COLD)
frozen("pollock-fish-frozen","新鲜明太鱼（生）",["明太鱼","狭鳕"],"海鲜",
       "新鲜生鱼、非即食，及时分装密封冷冻",4,8,COLD)
chilled("raw-fish-refrigerated","新鲜生鱼（品种未确认）",["鱼","鱼肉","鲜鱼","生鱼"],"海鲜",SEA,1,2,FDA,SEA_NOTE)
chilled("shrimp-refrigerated","鲜虾（生）",["虾","基围虾","对虾","青虾"],"海鲜",SEA,1,2,FDA,SEA_NOTE)
chilled("crayfish-refrigerated","鲜小龙虾（生）",["小龙虾","淡水小龙虾"],"海鲜",SEA,1,2,FDA,SEA_NOTE)
chilled("squid-refrigerated","鲜鱿鱼（生）",["鱿鱼","鲜鱿鱼"],"海鲜",SEA,1,2,FDA,SEA_NOTE)
chilled("scallop-refrigerated","鲜扇贝肉（生）",["扇贝肉","带子肉"],"海鲜",SEA,1,2,FDA,SEA_NOTE)
frozen("shrimp-frozen","鲜虾（生）",["虾","基围虾","对虾"],"海鲜","新鲜生虾，及时分装密封冷冻",3,6,FDA)
frozen("squid-frozen","鲜鱿鱼（生）",["鱿鱼"],"海鲜","新鲜生鱿鱼，及时分装密封冷冻",3,6,FDA)
frozen("scallop-frozen","鲜扇贝肉（生）",["扇贝肉","带子肉"],"海鲜","新鲜生扇贝肉，及时分装密封冷冻",3,6,FDA)
chilled("canned-seafood-open-refrigerated","常温型海鲜罐头（已开封）",["金枪鱼罐头","鱼罐头","沙丁鱼罐头"],"罐头食品",
        "正规商购原可常温保存的罐头；开罐后装洁净容器并冷藏",3,4,FDA,OPEN_NOTE+"不适用于原需冷藏或装罐方式不明的食品。")

# Eggs: USDA source for refrigerated raw intact eggs; Shanghai consumer
# guidance for cooked eggs, more conservative than one-week US chart.
chilled("egg-shell-refrigerated","鲜生鸡蛋（完整带壳）",["鸡蛋","生鸡蛋","鲜鸡蛋"],"蛋类",
        "正规购买、清洁完整的鲜生鸡蛋，已知新鲜日期并持续冷藏",21,35,COLD,
        "来源为美国冷藏完整带壳鸡蛋3–5周；不是从扫描起算，供应链及清洗习惯因地区而异，应按实际日期及标签缩短；破裂、污染或日期不明不适用。")
chilled("egg-cracked-refrigerated","生蛋液（自打蛋）",["蛋清","蛋黄","生蛋液"],"蛋类",
        "新鲜鸡蛋刚打入洁净密封容器，立即冷藏",2,4,COLD,
        "从打蛋起算，不得生食，不适用于长期常温、来源不明或污染蛋液。")
chilled("egg-cooked-refrigerated","熟鸡蛋（煮熟后冷藏）",["煮鸡蛋","熟鸡蛋","水煮蛋"],"蛋类",
        "新鲜鸡蛋煮熟后尽快密封冷藏，食用前确认储存情况",3,3,SHANGHAI_EGG,
        "按上海市场监管消费科普的熟蛋3天内建议；从烹饪时间起算，不适用于溏心蛋、反复加热或室温久放。")
chilled("egg-substitute-open-refrigerated","巴氏杀菌液态蛋替代品（已开封）",["液态蛋替代品","液态巴氏蛋"],"蛋类",
        OPENED+"；标签表明液态巴氏杀菌产品",3,3,FDA,OPEN_NOTE)
# Chinese 24h advice for opened milk/yogurt; unopened packaged products must
# rely on their labels, not an inferred generic expiration.
for id,name,aliases in (
    ("milk-open","牛奶（已开封）",["牛奶","鲜奶","鲜牛奶","低温奶","纯牛奶"]),
    ("yogurt-open","酸奶（已开封）",["酸奶","低温酸奶","常温酸奶"]),
):
    chilled(id+"-refrigerated",name,aliases,"乳制品",OPENED,1,1,TINGHU_MILK,
            "从开封时起24小时内尽快饮用；包装说明如更短，应选更短；不能用于未杀菌原奶、无日期或冷链不明产品。")
chilled("hard-cheese-open-refrigerated","硬质奶酪（已开封）",["切达奶酪","帕玛森奶酪","瑞士硬奶酪"],"乳制品",
        OPENED+"；明确为硬质奶酪",21,28,USDA_DAIRY,
        "USDA硬质奶酪开封后3–4周参考；不是软奶酪、奶油奶酪或散装来源不明乳制品。"+OPEN_NOTE)

# Domestic conservative advice for leftovers and tofu. No expiry is guaranteed.
for id,name,aliases,category in (
    ("cooked-rice","熟米饭（剩饭）",["剩米饭","剩饭","米饭","熟饭","炒饭"],"谷物"),
    ("cooked-pork","熟猪肉（剩菜）",["红烧肉","熟猪肉","剩猪肉"],"肉类"),
    ("cooked-beef","熟牛肉（剩菜）",["熟牛肉","剩牛肉","炖牛肉"],"肉类"),
    ("cooked-chicken","熟鸡肉（剩菜）",["熟鸡肉","剩鸡肉","烤鸡"],"肉类"),
    ("soup-leftover","熟汤/炖菜（剩余）",["汤","肉汤","骨汤","剩汤","炖菜"],"其他"),
    ("cooked-noodles","煮熟面条（剩余）",["熟面条","剩面条","煮面"],"谷物"),
):
    chilled(id+"-refrigerated",name,aliases,category,LEFT,1,1,BEIJING,LEFT_NOTE)
chilled("cooked-seafood-refrigerated","已煮熟海鲜（剩余，宜当餐）",["熟虾","熟鱼","熟海鲜"],"海鲜",
        LEFT,0,0,HUBEI,"宜当餐吃完，而不是存到当日下午；不能保证冷藏后继续食用。")
chilled("cooked-leaf-refrigerated","炒熟绿叶菜（剩余，宜当餐）",["熟菠菜","炒青菜","炒菠菜"],"果蔬",
        LEFT,0,0,HUBEI,"尽量当餐吃完，不建议保存过夜；无法及时妥善冷藏时丢弃。")
chilled("tofu-fresh-refrigerated","新鲜豆腐（散装，宜当天）",["豆腐","嫩豆腐","老豆腐","鲜豆腐","北豆腐","南豆腐"],"豆制品",
        "正规商购新鲜豆腐、非包装产品，买回后尽快冷藏",0,0,SAMR_TOFU,
        "监管消费提示：如非当天吃，立即冷藏并尽快食用。本目录取当天提醒，不代表一定可存到当天晚上。包装豆腐以标签为准。")

# Chinese leafy/berry advice: each specific food maps to the same source group,
# not invented individual measurements.
for id,name,aliases in (
    ("spinach","菠菜",["鲜菠菜"]),
    ("lettuce","生菜",["叶生菜","奶油生菜"]),
    ("bok-choy","小白菜",["青菜","上海青","油菜","青梗菜"]),
    ("napa-cabbage","大白菜",["白菜","娃娃菜"]),
    ("water-spinach","空心菜",["通菜"]),
    ("leaf-general","其他绿叶菜",["叶菜","绿叶菜","叶类蔬菜"]),
):
    chilled(id+"-refrigerated",name,aliases,"果蔬",LEAF,3,3,HUNAN,LEAF_NOTE)
for id,name,aliases in (
    ("strawberry","草莓",["鲜草莓"]),
    ("blueberry","蓝莓",["鲜蓝莓"]),
    ("grape","葡萄",["提子","鲜葡萄"]),
):
    chilled(id+"-refrigerated",name,aliases,"果蔬",BERRY,1,1,HUNAN,BERRY_NOTE)
for id,name,aliases in (
    ("green-bean","鲜豆角",["四季豆","芸豆","豇豆","长豆角"]),
    ("eggplant","茄子",["紫茄子"]),
    ("pepper","青椒",["甜椒","辣椒","彩椒"]),
    ("radish","萝卜",["白萝卜","红皮萝卜","青萝卜"]),
):
    pantry(id+"-room",name,aliases,"果蔬",COOL_VEG,3,5,HUNAN,COOL_VEG_NOTE,COOL)
for id,name,aliases in (
    ("tomato","番茄",["西红柿"]),
    ("cucumber","黄瓜",["青瓜"]),
):
    pantry(id+"-room",name,aliases,"果蔬",
           "新鲜完整未切开，冬季家庭阴凉处储存",5,5,SH_VEG,
           "来源为春节较低温条件下果类蔬菜可储备约5天量的计划建议，非保质期；成熟度、夏季高温或切开后不适用。",COOL)
for id,name,aliases in (
    ("potato","土豆",["马铃薯","洋芋"]),
    ("carrot","胡萝卜",["红萝卜"]),
    ("yam","山药",["淮山"]),
    ("taro","芋头",["芋艿"]),
    ("lotus-root","莲藕",["藕"]),
):
    pantry(id+"-room",name,aliases,"果蔬",
           "新鲜完整未切开；表面干燥，冬季家庭阴凉处储存",10,10,SH_VEG,
           "来源为春节较低温条件下根茎类约10天的库存计划，不适用于高温季节、切开或受损食材；土豆变绿或发芽时不要食用。",COOL)
chilled("watermelon-cut-refrigerated","西瓜（已切开）",["切西瓜","半个西瓜"],"果蔬",
        "用洁净刀具切开、洁净容器密封后立即冷藏",1,1,HUBEI_CUT,
        "从切开起算，24小时内尽快吃；避免交叉污染，有变质迹象勿食。")
chilled("apple-whole-refrigerated","苹果（完整）",["苹果","红苹果","青苹果"],"果蔬",
        "新鲜完整无明显损伤，家庭持续冷藏、与易熟果蔬分开",28,42,FDA_FRUIT,
        "FDA转述FoodKeeper苹果冷藏4–6周的品质参考，非安全期；不适用于已切开或已久放苹果，应每日检查实际状态并提前消费。")
pantry("apple-whole-room","苹果（完整）",["苹果","红苹果","青苹果"],"果蔬",
       "新鲜完整无损伤、未切开",21,21,FDA_FRUIT,
       "FDA转述FoodKeeper苹果储藏柜3周的品质参考，非安全期；实际家中湿热条件应缩短。",COOL)
chilled("pomegranate-whole-refrigerated","石榴（完整）",["新鲜石榴"],"果蔬",
        "新鲜完整无明显损伤，未剥籽，持续冷藏",28,84,FDA_FRUIT,
        "FDA转述FoodKeeper冷藏1–3个月品质参考；按每月28天保守换算，实际不新鲜或已剥开不适用。")
pantry("pomegranate-whole-room","石榴（完整）",["新鲜石榴"],"果蔬",
       "新鲜完整无明显损伤、未剥籽",2,5,FDA_FRUIT,
       "FDA转述FoodKeeper储藏柜2–5天品质参考，非安全期。",COOL)
for id,name,aliases in (
    ("dry-mushroom","干香菇/干食用菌",["干香菇","干蘑菇","干菌菇"]),
    ("dry-fungus","干木耳（未泡发）",["黑木耳","干木耳"]),
):
    pantry(id+"-room",name,aliases,"果蔬","正规干制、未泡发、完全干燥防潮密封",84,168,ZHIFU_MUSHROOM,
           "干菌类3–6个月品质建议，按每月28天保守换算；不是泡发后的保存期，泡发后需尽快加工食用；潮湿、霉变应丢弃。")

for id,name,aliases in (
    ("steamed-bun","馒头（熟制无馅）",["白馒头","馍"]),
    ("flatbread","烧饼（熟制无馅）",["烧饼","饼"]),
    ("bread","面包（普通无馅）",["吐司","白面包"]),
):
    chilled(id+"-refrigerated",name,aliases,"谷物",BREAD,2,2,HUNAN,BREAD_NOTE)
chilled("fresh-wet-rice-noodle-refrigerated","鲜湿米线（未煮）",["湿米粉","鲜米线"],"谷物",
        "正规商购鲜湿米线，未煮、密封持续冷藏，不含发酵米面制品",2,3,HUNAN_2020,
        "参考鲜湿米线冷藏2–3天；品牌标签若更短应以标签为准，来源或日期不明不应用于判断安全。")
chilled("soft-cake-refrigerated","柔软糕点（无奶油）",["软糕点","蛋糕坯"],"谷物",
        "新鲜正规熟制、不含易腐奶油，密封冷藏",2,2,HUNAN,
        "参考熟制糕点2天内，含鲜奶油或其他易腐馅料不适用。")
chilled("cream-cake-refrigerated","奶油蛋糕（宜当天）",["鲜奶油蛋糕","生日蛋糕"],"谷物",
        "正规购买并全程冷藏，包装说明优先",0,0,HUNAN,
        "当天尽快食用；不是保证能放到当天晚上，室温久置、日期不明或冷链中断不适用。")
pantry("rice-dry-room","干大米（生米）",["大米","生米","白米","籼米","粳米"],"谷物",
       "正规购买的干燥普通白米，洁净容器防潮密封",28,56,SH_RICE,
       "上海农业农村委建议一次购买1–2个月用量；按每月28天保守换算。"+GRAIN_NOTE)
pantry("flour-dry-room","干面粉（小麦粉）",["面粉","小麦粉","白面"],"谷物",
       "正规购买、干燥密封，避免高温潮湿",84,84,QD_GRAIN,
       "青岛粮食部门一般不超过3个月的家庭购买/库存建议；按每月28天保守换算。"+GRAIN_NOTE)
chilled("juice-open-refrigerated","果汁饮料（已开封）",["果汁","包装果汁","橙汁饮料"],"饮料",
        OPENED+"；正规商购果汁饮料，非现榨无标签",2,2,HUNAN,
        OPEN_NOTE+"监管储藏提示开封后2天内，具体饮料产品标签优先。")

# Official SAMR general oil guidance and Hami differentiated oil consumption
# timing. These quality/inventory reminders are not shelf life for unlabelled oils.
pantry("vegetable-oil-open-room","食用植物油（已开封）",["食用油","植物油","调和油"],"调味品",
       "正规商购符合标签的食用油，已开封、密封避光，非散装来源不明",84,84,SAMR_OIL,
       OIL_NOTE+"市监总局建议3个月内用完，按每月28天保守换算。")
for id,name,aliases,lo,hi in (
    ("soybean-oil-open","大豆油（已开封）",["大豆油","豆油"],1,2),
    ("sunflower-oil-open","葵花籽油（已开封）",["葵花籽油","葵花油"],1,2),
    ("olive-oil-open","橄榄油（已开封）",["橄榄油"],2,3),
    ("rapeseed-oil-open","菜籽油（已开封）",["菜籽油","菜油"],2,3),
    ("peanut-oil-open","花生油（已开封）",["花生油"],2,3),
):
    source = HAMI_OIL if id != "peanut-oil-open" else SAMR_OIL
    note = f"参考市监消费提示{lo}–{hi}个月内用完，按每月28天保守换算。"
    # SAMR general oil cap <= three months; use fixed cap for peanut oil,
    # instead of longer 3–4 months from local source.
    if id == "peanut-oil-open":
        lo,hi=3,3
        note="采用市监总局普通食用植物油3个月内建议，按每月28天保守换算。"
    pantry(id+"-room",name,aliases,"调味品",
           "正规商购油、已开封，使用后立即密封避光",lo*28,hi*28,source,OIL_NOTE+note)


def snapshot():
    return dict(schema_version=1,dataset_version=VERSION,updated_date=UPDATED_DATE,
                disclaimer=DISCLAIMER, entries=sorted(ENTRIES,key=lambda e:e["id"]))


def encoded_snapshot():
    return (json.dumps(snapshot(),ensure_ascii=False,sort_keys=True,indent=2)+"\n").encode("utf-8")


def main():
    here=Path(__file__).resolve().parent
    parser=argparse.ArgumentParser(description="Generate identical server and Android offline catalog snapshots")
    parser.add_argument("--check",action="store_true")
    args=parser.parse_args()
    data=encoded_snapshot()
    assert len(data)<=256*1024
    destinations=(here/"food_catalog_v1.json",here.parent/"app/src/main/assets/food_catalog_v1.json")
    for dest in destinations:
        if args.check:
            if not dest.exists() or dest.read_bytes()!=data:
                raise SystemExit(f"Catalog snapshot differs from source: {dest}")
        else:
            dest.parent.mkdir(parents=True,exist_ok=True)
            dest.write_bytes(data)
    print(f"{VERSION}: {len(ENTRIES)} condition/storage variants, {len(data)} bytes")


if __name__=="__main__":
    main()
