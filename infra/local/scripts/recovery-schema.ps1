function Get-MorrowRecoverySchemaState {
    param([int[]] $Shape)
    if ($Shape.Count -ne 18) { throw 'Could not determine the transaction recovery schema state.' }

    $common = $Shape[0] -eq 1 -and $Shape[5] -eq 1 -and $Shape[6] -eq 1 -and $Shape[9] -eq 1 -and $Shape[11] -eq 0
    # The later merchant migration uses INT NOT NULL; recovery also permits BIGINT NOT NULL.
    $complete = $common -and $Shape[1] -eq 1 -and $Shape[2] -eq 1 -and
        $Shape[3] -eq 1 -and $Shape[4] -eq 1 -and $Shape[17] -eq 3 -and
        $Shape[7] -eq 1 -and $Shape[8] -eq 1 -and $Shape[10] -eq 7 -and
        $Shape[12] -eq 0 -and $Shape[13] -eq 0 -and $Shape[14] -eq 1 -and
        $Shape[15] -eq 0 -and $Shape[16] -eq 1
    if ($complete) { return 'complete' }

    # BE-06/07 already has a generated open-group column; upstream order.version is nullable INT.
    $fresh = $common -and $Shape[1] -eq 0 -and $Shape[2] -eq 0 -and
        $Shape[3] -eq 0 -and $Shape[4] -eq 0 -and $Shape[17] -eq 2 -and
        $Shape[7] -eq 0 -and $Shape[8] -eq 0 -and $Shape[10] -eq 0 -and
        $Shape[12] -eq 1 -and $Shape[13] -eq 1 -and $Shape[14] -eq 0 -and
        $Shape[15] -eq 1 -and $Shape[16] -eq 0
    if ($fresh) { return 'fresh' }
    return 'conflict'
}
