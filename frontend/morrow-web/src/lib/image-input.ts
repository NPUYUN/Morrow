export async function readImage(file: File): Promise<string> {
  if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type))
    throw new Error('请选择PNG、JPEG或WebP图片。')
  if (!file.size || file.size > 2 * 1024 * 1024) throw new Error('图片大小须在2MB以内。')
  const source = await new Promise<string>((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result))
    reader.onerror = () => reject(new Error('图片读取失败，请重新选择。'))
    reader.readAsDataURL(file)
  })
  const image = new Image()
  image.src = source
  try {
    await image.decode()
  } catch {
    throw new Error('图片无法打开，请更换有效图片。')
  }
  return source
}
