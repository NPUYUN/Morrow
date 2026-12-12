export function canAppendReview(review: Record<string, any> | undefined) {
  return Boolean(
    review?.orderId &&
    review.orderItemId &&
    review.canAppend !== false &&
    review.appendable !== false &&
    !review.append &&
    !review.appendContent &&
    !review.appendedAt &&
    !review.appendCreatedAt,
  )
}
