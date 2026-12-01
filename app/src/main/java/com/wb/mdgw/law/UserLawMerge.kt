package com.wb.mdgw.law

/**
 * 内置全国库与用户自建库的合并规则（纯 JVM，可单测）。
 *
 * - 内置法律只读，不物理删除；用户「删除」= 记入 [UserLawData.hiddenLawIds]，仅屏蔽。
 * - 用户新增的法律与内置同名时，以用户版本覆盖（便于勘误或补充）。
 * - 别名表同步裁剪，避免指向已被隐藏的法律。
 */
object UserLawMerge {

    /** 稳定 key：优先 lawId，缺失时退化为法名 */
    fun lawKey(law: NationalLaw): String = law.lawId.ifBlank { law.lawName }

    fun mergedCorpus(builtin: NationalLawCorpus?, user: UserLawData): NationalLawCorpus? {
        if (builtin == null && user.laws.isEmpty()) return null
        val base = builtin ?: NationalLawCorpus()
        val userNames = user.laws.map { it.lawName }.toSet()
        val kept = base.laws.filter { lawKey(it) !in user.hiddenLawIds && it.lawName !in userNames }
        val added = user.laws.filter { it.lawName.isNotBlank() }
        val all = kept + added

        val names = all.map { it.lawName }.toSet()
        return base.copy(
            laws = all,
            alias = base.alias.filterValues { it in names },
            lawCount = all.size,
            articleCount = all.sumOf { it.articles.size }
        )
    }

    /** 用户自建法律的法名集合，供核验结果标注来源 */
    fun customLawNames(user: UserLawData): Set<String> =
        user.laws.filter { it.lawName.isNotBlank() }.map { it.lawName }.toSet()
}
