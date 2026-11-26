import { getGraphDataPath, loadJsonConfig } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
/**
 * 知识图谱合并工具
 * 用于将多个图谱数据合并成一个完整的图谱
 */

/**
 * 清洗标题前缀，移除类似“项目一”、“任务1”、“第十二章”等编号前缀，仅保留主标题。
 * 若清洗后为空，则返回原始标题。
 */
function sanitizeTitle(title) {
  if (!title || typeof title !== 'string') return title
  const original = title.trim()
  let t = original

  // 处理 “第X章/节/课/部分” 前缀
  t = t.replace(/^\s*第\s*[一二三四五六七八九十百零〇两\d]+\s*(章|节|课|部分)\s*(?:[、:：.\-]\s*)?/u, '')
  // 处理 “项目/任务/专题/单元/章节 + 编号（中文或数字）” 前缀
  t = t.replace(/^\s*(项目|任务|专题|单元|章节)\s*[（(]?\s*[一二三四五六七八九十百零〇两\d]+\s*[）)]?\s*(?:[、:：.\-]\s*)?/u, '')
  // 兜底：无标点仅空格分隔
  t = t.replace(/^\s*(项目|任务|专题|单元|章节)\s*[一二三四五六七八九十百零〇两\d]+\s+/u, '')

  t = t.trim()
  return t.length === 0 ? original : t
}

/**
 * 合并所有图谱数据
 * @param {Array} unitList - 单元列表数据
 * @param {Object} catalogData - 目录数据
 * @returns {Promise<Object>} 合并后的图谱数据
 */
export async function mergeAllGraphData(unitList, catalogData) {
  // 数据验证
  if (!unitList || !Array.isArray(unitList)) {
    console.error('无效的unitList数据:', unitList)
    throw new Error('unitList 数据无效')
  }
  
  if (!catalogData) {
    console.error('无效的catalogData数据:', catalogData)
    throw new Error('catalogData 数据无效')
  }
  
  const allNodes = []
  const allEdges = []
  const allCombos = []
  const nodeIdMap = new Map() // 用于防止节点ID冲突和重复
  const processedNodes = new Set() // 已处理的原始节点ID
  const includedLessonIds = new Set() // 实际合并成功的 lessonId
  
  // 获取所有课程的lessonId
  const allLessonIds = []
  unitList.forEach(unit => {
    // 检查unit和其lessonList是否存在
    if (!unit || !unit.lessonList || !Array.isArray(unit.lessonList)) {
      console.warn('无效的unit数据:', unit)
      return
    }
    
    unit.lessonList.forEach(lesson => {
      // 检查lesson是否存在且有有效的id
      if (!lesson || !lesson.id) {
        console.warn('无效的lesson数据:', lesson)
        return
      }
      
      allLessonIds.push({
        id: lesson.id,
        name: lesson.name || '未知课程',
        unitName: unit.name || '未知单元'
      })
    })
  })
  
  console.log('准备加载的课程数量:', allLessonIds.length)
  
  // 逐个加载图谱数据
  for (const lesson of allLessonIds) {
    try {
      const path = getGraphDataPath(lesson.id)
      if (!path) {
        throw new Error('未选择书籍，无法获取图谱路径')
      }
      const data = await loadJsonConfig(path)
      
      // 处理节点，避免重复和ID冲突
      if (data.nodes && Array.isArray(data.nodes)) {
        data.nodes.forEach(node => {
          if (!node || !node.id) {
            console.warn(`课程 ${lesson.id} 中的无效节点:`, node)
            return
          }
          const originalId = node.id
          if (processedNodes.has(originalId)) {
            return
          }
          const uniqueId = `${lesson.id}_${originalId}`
          const processedNode = {
            ...node,
            id: uniqueId,
            originalId: originalId,
            lessonId: lesson.id,
            lessonName: lesson.name,
            unitName: lesson.unitName,
            comboId: `lesson_${lesson.id}`
          }
          // 清洗节点标题，移除编号前缀
          if (processedNode.label) {
            processedNode.label = sanitizeTitle(processedNode.label)
          }
          allNodes.push(processedNode)
          nodeIdMap.set(originalId, uniqueId)
          processedNodes.add(originalId)
          includedLessonIds.add(lesson.id)
        })
      }
      
      // 处理边，更新节点引用
      if (data.edges && Array.isArray(data.edges)) {
        data.edges.forEach(edge => {
          if (!edge || !edge.source || !edge.target) {
            console.warn(`课程 ${lesson.id} 中的无效边:`, edge)
            return
          }
          const sourceUniqueId = nodeIdMap.get(edge.source)
          const targetUniqueId = nodeIdMap.get(edge.target)
          if (sourceUniqueId && targetUniqueId) {
            allEdges.push({
              ...edge,
              source: sourceUniqueId,
              target: targetUniqueId,
              lessonId: lesson.id,
              lessonName: lesson.name
            })
          }
        })
      }
    } catch (error) {
      console.warn(`无法加载课程 ${lesson.id} 的图谱数据:`, error)
    }
  }
  
  // 使用 combo 组织层级：textbook -> unit -> lesson（不新增任何边）
  // 取消 combos：不再生成教材/项目/任务分组

  unitList.forEach(unit => {
    if (!unit || !unit.id || !unit.lessonList) return
    const unitComboId = `unit_${unit.id}`
    // 仅当该单元下存在已合并的 lesson 才创建 unit combo
    const hasIncludedLesson = unit.lessonList.some(lesson => includedLessonIds.has(lesson.id))
    if (!hasIncludedLesson) return
    // no combo

    unit.lessonList.forEach(lesson => {
      if (!lesson || !lesson.id || !includedLessonIds.has(lesson.id)) return
      // no combo
    })
  })

  // 创建用于目录关系的最小结构节点与边（不改变原有知识关系）
  const structuralNodes = []
  const structuralEdges = []
  // 教材节点始终存在
  structuralNodes.push({
    id: 'textbook_root',
    label: catalogData?.name || '教材',
    isStructural: true,
    level: 0,
  })

  // 项目与任务（lesson根）连接：若无图数据则创建占位根节点
  unitList.forEach(unit => {
    if (!unit || !unit.id || !unit.lessonList) return

    const unitNodeId = `unit_${unit.id}_node`
    structuralNodes.push({
      id: unitNodeId,
      label: sanitizeTitle(unit.name || `项目${unit.id}`),
      isStructural: true,
      level: 0,
    })
    structuralEdges.push({ source: 'textbook_root', target: unitNodeId, type: '父子' })

    unit.lessonList.forEach(lesson => {
      if (!lesson || !lesson.id) return
      // 查找该 lesson 的根节点（原始ID就是 lessonId）
      let lessonRoot = allNodes.find(n => n && n.originalId === lesson.id && n.lessonId === lesson.id)

      // 若未找到，创建占位根节点
      if (!lessonRoot) {
        const placeholderId = `${lesson.id}_${lesson.id}`
        lessonRoot = {
          id: placeholderId,
          originalId: lesson.id,
          lessonId: lesson.id,
          label: sanitizeTitle(lesson.name || lesson.id),
          isPlaceholder: true,
          level: 1
        }
        allNodes.push(lessonRoot)
      }

      structuralEdges.push({ source: unitNodeId, target: lessonRoot.id, type: '父子' })
    })
  })

  allNodes.push(...structuralNodes)
  allEdges.push(...structuralEdges)
  
  console.log('合并后的数据:', {
    节点数量: allNodes.length,
    边数量: allEdges.length
  })
  
  // 控制台输出：符合 G6 渲染的数据结构（仅 nodes 与 edges）
  try {
    // 为避免日志过大，可按需裁剪；此处完整输出
    // console.log('[MergedGraphData]', JSON.stringify({ nodes: allNodes, edges: allEdges }, null, 2))
  } catch (e) {
    console.warn('打印合并数据失败:', e)
  }

  return {
    nodes: allNodes,
    edges: allEdges
  }
}

/**
 * 按照catalog.json结构添加任务节点和连接
 * @param {Array} allNodes - 所有节点
 * @param {Array} allEdges - 所有边
 * @param {Array} unitList - 单元列表
 * @param {Array} projectNodes - 项目节点列表
 */
// 删除结构性扩展：不再新增任务/项目/根等派生节点与边

/**
 * 原来的addRootConnections函数，现在不再使用，保留作为备用
 */
// 删除根连接的派生逻辑

/**
 * 添加跨课程的知识点关联
 * @param {Array} allNodes - 所有节点
 * @param {Array} allEdges - 所有边
 */
// 删除跨课程自动关联的派生逻辑

/**
 * 根据lessonId获取课程名称
 * @param {String} lessonId - 课程ID
 * @param {Array} unitList - 单元列表
 * @returns {String} 课程名称
 */
export function getLessonNameById(lessonId, unitList) {
  if (!lessonId || !unitList || !Array.isArray(unitList)) {
    return '未知课程'
  }
  
  for (const unit of unitList) {
    if (!unit || !unit.lessonList || !Array.isArray(unit.lessonList)) {
      continue
    }
    
    for (const lesson of unit.lessonList) {
      if (lesson && lesson.id === lessonId) {
        return lesson.name || '未知课程'
      }
    }
  }
  return '未知课程'
}

/**
 * 获取单元名称
 * @param {String} lessonId - 课程ID
 * @param {Array} unitList - 单元列表
 * @returns {String} 单元名称
 */
export function getUnitNameByLessonId(lessonId, unitList) {
  if (!lessonId || !unitList || !Array.isArray(unitList)) {
    return '未知单元'
  }
  
  for (const unit of unitList) {
    if (!unit || !unit.lessonList || !Array.isArray(unit.lessonList)) {
      continue
    }
    
    for (const lesson of unit.lessonList) {
      if (lesson && lesson.id === lessonId) {
        return unit.name || '未知单元'
      }
    }
  }
  return '未知单元'
}