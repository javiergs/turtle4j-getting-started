/**
 * Mapping and localization. {@link autonomy.slam.OccupancyGrid} accumulates scans into a log-odds map.
 * {@link autonomy.slam.ScanMatcher} aligns a scan with the map, and {@link autonomy.slam.SlamMapper} uses
 * the alignment to correct odometry drift before adding each scan.
 */
package autonomy.slam;
