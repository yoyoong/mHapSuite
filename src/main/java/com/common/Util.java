package com.common;

import com.bean.BedInfo;
import com.bean.MHapInfo;
import com.bean.R2Info;
import com.bean.Region;
import com.itextpdf.awt.DefaultFontMapper;
import com.itextpdf.text.Document;
import com.itextpdf.text.DocumentException;
import com.itextpdf.text.Rectangle;
import com.itextpdf.text.pdf.PdfContentByte;
import com.itextpdf.text.pdf.PdfTemplate;
import com.itextpdf.text.pdf.PdfWriter;
import htsjdk.tribble.readers.TabixReader;
import org.apache.commons.math3.distribution.BinomialDistribution;
import org.jfree.chart.ChartUtils;
import org.jfree.chart.JFreeChart;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.io.*;
import java.util.List;
import java.util.*;

public class Util {
    public static final Logger log = LoggerFactory.getLogger(Util.class);

    // mHap lines (and the reads they hold) that parseMhapFile skipped because their methylation
    // string contains "." (a CpG site without a call); summed over all calls of parseMhapFile
    private long skippedMissingLines = 0;
    private long skippedMissingReads = 0;

    public long getSkippedMissingLines() {
        return skippedMissingLines;
    }

    public long getSkippedMissingReads() {
        return skippedMissingReads;
    }

    public Region parseRegion(String regionStr) {
        Region region = new Region();
        region.setChrom(regionStr.split(":")[0]);
        region.setStart(Integer.valueOf(regionStr.split(":")[1].split("-")[0]));
        region.setEnd(Integer.valueOf(regionStr.split(":")[1].split("-")[1]));
        return region;
    }

    public List<Integer> parseCpgFile(String cpgPath, Region region) throws Exception {
        List<Integer> cpgPosList = new ArrayList<>();
        TabixReader tabixReader = new TabixReader(cpgPath);
        TabixReader.Iterator cpgIterator = tabixReader.query(region.getChrom(), region.getStart(), region.getEnd());
        String cpgLine = "";
        while((cpgLine = cpgIterator.next()) != null) {
            if (cpgLine.split("\t").length < 3) {
                continue;
            } else {
                cpgPosList.add(Integer.valueOf(cpgLine.split("\t")[1]));
            }
        }

        tabixReader.close();
        return cpgPosList;
    }

    public Map<String, List<Integer>> parseWholeCpgFile(String cpgPath) throws Exception {
        TreeMap<String, List<Integer>> cpgPosListMap = new TreeMap<>();

        List<Integer> cpgPosList = new ArrayList<>();
        TabixReader tabixReader = new TabixReader(cpgPath);
        String cpgLine = tabixReader.readLine();
        String lastChr = cpgLine.split("\t")[0];
        while(cpgLine != null && !cpgLine.equals("")) {
            if (cpgLine.split("\t").length < 3) {
                continue;
            } else {
                if (lastChr.equals(cpgLine.split("\t")[0])) {
                    cpgPosList.add(Integer.valueOf(cpgLine.split("\t")[1]));
                } else {
                    cpgPosListMap.put(lastChr, cpgPosList);
                    lastChr = cpgLine.split("\t")[0];
                    cpgPosList = new ArrayList<>();
                    cpgPosList.add(Integer.valueOf(cpgLine.split("\t")[1]));
                }
                cpgLine = tabixReader.readLine();
            }
        }
        cpgPosListMap.put(lastChr, cpgPosList);
        log.info("Read cpg file success.");

        tabixReader.close();
        return cpgPosListMap;
    }

    public List<Integer> parseCpgFileWithShift(String cpgPath, Region region, Integer shift) throws Exception {
        List<Integer> cpgPosList = new ArrayList<>();
        TabixReader tabixReader = new TabixReader(cpgPath);
        Integer start = region.getStart() - shift > 1 ? region.getStart() - shift : 1;
        TabixReader.Iterator cpgIterator = tabixReader.query(region.getChrom(), start, region.getEnd() + shift);
        String cpgLine = "";
        while((cpgLine = cpgIterator.next()) != null) {
            if (cpgLine.split("\t").length < 3) {
                continue;
            } else {
                cpgPosList.add(Integer.valueOf(cpgLine.split("\t")[1]));
            }
        }

        tabixReader.close();
        return cpgPosList;
    }

    public List<Region> getBedRegionList(String bedFile) throws Exception {
        List<Region> regionList = new ArrayList<>();
        BufferedReader bufferedReader = new BufferedReader(new FileReader(new File(bedFile)));
        String bedLine = "";
        while ((bedLine = bufferedReader.readLine()) != null && !bedLine.equals("")) {
            Region region = new Region();
            if (bedLine.split("\t").length < 3) {
                log.error("Interval not in correct format.");
                break;
            }
            region.setChrom(bedLine.split("\t")[0]);
            region.setStart(Integer.valueOf(bedLine.split("\t")[1]) + 1);
            region.setEnd(Integer.valueOf(bedLine.split("\t")[2]));
            regionList.add(region);
        }
        return regionList;
    }

    public List<BedInfo> parseBedFile(String bedFile, Region region) throws Exception {
        BufferedReader bufferedReader = new BufferedReader(new FileReader(new File(bedFile)));
        String bedLine = "";
        List<BedInfo> bedInfoList = new ArrayList<>();
        while ((bedLine = bufferedReader.readLine()) != null) {
            BedInfo bedInfo = new BedInfo();
            if (bedLine.split("\t").length >= 3) {
                bedInfo.setChrom(bedLine.split("\t")[0]);
                bedInfo.setStart(Integer.valueOf(bedLine.split("\t")[1]));
                bedInfo.setEnd(Integer.valueOf(bedLine.split("\t")[2]));
                if (bedInfo.getEnd() >= region.getStart() && bedInfo.getStart() <= region.getEnd()) {
                    if (bedInfo.getEnd() >= region.getStart() && bedInfo.getStart() <= region.getStart()) {
                        bedInfo.setStart(region.getStart());
                    }
                    if (bedInfo.getEnd() >= region.getEnd() && bedInfo.getStart() <= region.getEnd()) {
                        bedInfo.setEnd(region.getEnd());
                    }
                    bedInfoList.add(bedInfo);
                }
            }
        }
        return bedInfoList;
    }

    public BufferedWriter createOutputFile(String directory, String fileName) throws IOException {
        String filePath = "";
        if (directory != null && !directory.equals("")) {
            // create the output directory
            File outputDir = new File(directory);
            if (!outputDir.exists()){
                if (!outputDir.mkdirs()){
                    log.error("create" + outputDir.getAbsolutePath() + "fail");
                    return null;
                }
            }
            filePath = directory + "/" + fileName;
        } else {
            filePath = fileName;
        }

        // create the output file
        File file = new File(filePath);
        if (!file.exists()) {
            if (!file.createNewFile()) {
                log.error("create" + file.getAbsolutePath() + "fail");
                return null;
            }
        } else {
            FileWriter fileWriter =new FileWriter(file.getAbsoluteFile());
            fileWriter.write("");  //写入空
            fileWriter.flush();
            fileWriter.close();
        }
        FileWriter fileWriter = new FileWriter(file.getAbsoluteFile(), true);
        BufferedWriter bufferedWriter = new BufferedWriter(fileWriter);

        return bufferedWriter;
    }

    public List<Integer> getCpgPosListInRegion(List<Integer> cpgPosList, Region region) throws Exception {
        // CpG sites with region.start <= pos <= region.end; cpgPosList is sorted.
        // The end index is exclusive. It used to start at size() - 1, which dropped the last CpG site
        // of the region whenever cpgPosList held no CpG site after the region end.
        int cpgStartPos = 0;
        while (cpgStartPos < cpgPosList.size() && cpgPosList.get(cpgStartPos) < region.getStart()) {
            cpgStartPos++;
        }
        int cpgEndPos = cpgStartPos;
        while (cpgEndPos < cpgPosList.size() && cpgPosList.get(cpgEndPos) <= region.getEnd()) {
            cpgEndPos++;
        }

        return cpgPosList.subList(cpgStartPos, cpgEndPos);
    }

    public List<MHapInfo> parseMhapFile(String mhapPath, Region region, String strand, Boolean isMerge) throws IOException, InterruptedException {
        TabixReader tabixReader = new TabixReader(mhapPath);
        TabixReader.Iterator mhapIterator = tabixReader.query(region.getChrom(), region.getStart() - 1, region.getEnd());
        List<MHapInfo> mHapInfoList = new ArrayList<>();
        String mHapLine = "";
        Integer lineCnt = 0;
        while((mHapLine = mhapIterator.next()) != null) {
            lineCnt++;
            if (lineCnt % 1000000 == 0) {
                log.info("Read " + region.getChrom() + " mhap " + lineCnt + " lines.");
            }
            if ((strand.equals("plus") && mHapLine.split("\t")[5].equals("-")) ||
                    (strand.equals("minus") && mHapLine.split("\t")[5].equals("+"))) {
                continue;
            }
            if (mHapLine.split("\t")[3].contains(".")) { // include missing site(.), filter
                skippedMissingLines++;
                skippedMissingReads += Long.parseLong(mHapLine.split("\t")[4]);
                continue;
            }
            MHapInfo mHapInfo = new MHapInfo(mHapLine.split("\t")[0], Integer.valueOf(mHapLine.split("\t")[1]),
                    Integer.valueOf(mHapLine.split("\t")[2]), mHapLine.split("\t")[3],
                    Integer.valueOf(mHapLine.split("\t")[4]), mHapLine.split("\t")[5]);
            if (isMerge) {
                mHapInfoList.add(mHapInfo);
            } else {
                Integer cnt = mHapInfo.getCnt();
                if (cnt > 1) {
                    for (int i = 0; i < cnt; i++) {
                        mHapInfo.setCnt(1);
                        mHapInfoList.add(mHapInfo);
                    }
                } else {
                    mHapInfoList.add(mHapInfo);
                }
            }
        }

        tabixReader.close();
        return mHapInfoList;
    }
    
    public List<Region> splitRegionToSmallRegion(Region region, Integer splitSize, Integer shift) {
        List<Region> regionList = new ArrayList<>();
        if (region.getEnd() - region.getStart() > splitSize) {
            Integer regionNum = (region.getEnd() - region.getStart()) / splitSize + 1;
            for (int i = 0; i < regionNum; i++) {
                Region newRegion = new Region();
                newRegion.setChrom(region.getChrom());
                newRegion.setStart(region.getStart());
                if (region.getStart() + splitSize + shift - 1 <= region.getEnd()) {
                    newRegion.setEnd(region.getStart() + splitSize + shift - 1);
                } else {
                    newRegion.setEnd(region.getEnd());
                }
                regionList.add(newRegion);
                if (newRegion.getEnd() - shift + 1 < 1) {
                    region.setStart(newRegion.getEnd() + 1);
                } else {
                    region.setStart(newRegion.getEnd() - shift + 1);
                }
            }
        } else {
            regionList.add(region);
        }
        return regionList;
    }

    public Integer[][] getCpgHpMat(List<MHapInfo> mHapInfoList, List<Integer> cpgPosList, List<Integer> cpgPosListInRegion) {
        Integer[][] cpgHpMatInRegion = new Integer[mHapInfoList.size()][cpgPosListInRegion.size()];

        for (int i = 0; i < cpgPosListInRegion.size(); i++) {
            for (int j = 0; j < mHapInfoList.size(); j++) {
                MHapInfo mHapInfo = mHapInfoList.get(j);
                if (cpgPosListInRegion.get(i) >= mHapInfo.getStart() && cpgPosListInRegion.get(i) <= mHapInfo.getEnd()) {
                    // 获取某个在区域内的位点在mhap的cpg中的相对位置
                    Integer pos = cpgPosList.indexOf(cpgPosListInRegion.get(i)) - cpgPosList.indexOf(mHapInfo.getStart());
                    for (int k = pos; k < mHapInfo.getCpg().length(); k++) {
                        if (i + k - pos < cpgPosListInRegion.size()) {
                            if (mHapInfo.getCpg().charAt(k) == '0') {
                                cpgHpMatInRegion[j][i + k - pos] = 0;
                            } else {
                                cpgHpMatInRegion[j][i + k - pos] = 1;
                            }
                        }
                    }
                }
            }
        }
        return cpgHpMatInRegion;
    }

    /**
     * Returns the calls of a read at the CpG sites of the region (cpgPosListInRegion), or "" when the
     * read holds none of them. cpgPosList must hold the region and the read start or end (Stat fetches
     * every CpG site of the reads). The read itself is not changed: a caller that keeps the result must
     * also move the read start and end to the first and last kept CpG site, max(start, first region
     * CpG) and min(end, last region CpG).
     * A read that spans the whole region used to lose its last CpG site in the region.
     */
    public String cutReads(MHapInfo mHapInfo, List<Integer> cpgPosList, List<Integer> cpgPosListInRegion) {
        String cpg = mHapInfo.getCpg();
        if (cpgPosListInRegion.size() < 1) {
            return "";
        }
        Integer cpgStart = cpgPosListInRegion.get(0);
        Integer cpgEnd = cpgPosListInRegion.get(cpgPosListInRegion.size() - 1);
        if (mHapInfo.getEnd() < cpgStart || mHapInfo.getStart() > cpgEnd) {
            return "";
        }

        int last = cpgPosList.size() - 1;
        int readFirst = indexOfList(cpgPosList, 0, last, mHapInfo.getStart());
        if (readFirst < 0) {
            // the read starts before cpgPosList (a long read, further from the region than the flank
            // fetched by the caller): locate it from its last CpG site instead
            int readLast = indexOfList(cpgPosList, 0, last, mHapInfo.getEnd());
            readFirst = readLast < 0 ? Integer.MIN_VALUE : readLast - (cpg.length() - 1);
        }
        int keepFirst = indexOfList(cpgPosList, 0, last, Math.max(mHapInfo.getStart(), cpgStart));
        int keepLast = indexOfList(cpgPosList, 0, last, Math.min(mHapInfo.getEnd(), cpgEnd));
        if (readFirst == Integer.MIN_VALUE || keepFirst < 0 || keepLast < 0 || keepFirst < readFirst
                || keepLast - readFirst >= cpg.length()) {
            throw new IllegalArgumentException("Read " + mHapInfo.getChrom() + ":" + mHapInfo.getStart() + "-"
                    + mHapInfo.getEnd() + " " + cpg + " does not match the CpG sites of the CpG file;"
                    + " check that the mHap file and the CpG file use the same genome.");
        }

        return cpg.substring(keepFirst - readFirst, keepLast - readFirst + 1);
    }

    /**
     * Flank (bp) to fetch on both sides of a region with parseCpgFileWithShift so that the CpG list
     * holds every CpG site of every read (at least minShift). Reads can reach further than a fixed
     * flank, and positions inside a read are found from its start in the CpG list.
     */
    public Integer getShiftCoveringReads(List<MHapInfo> mHapInfoList, Region region, Integer minShift) {
        int shift = minShift;
        for (MHapInfo mHapInfo : mHapInfoList) {
            shift = Math.max(shift, region.getStart() - mHapInfo.getStart());
            shift = Math.max(shift, mHapInfo.getEnd() - region.getEnd());
        }
        return shift;
    }

    public R2Info getR2FromMat(Integer[][] cpgHpMat, Integer col1, Integer col2, Integer r2Cov) {
        R2Info r2Info = new R2Info();

        Integer N00 = 0;
        Integer N01 = 0;
        Integer N10 = 0;
        Integer N11 = 0;

        for (int i = 0; i < cpgHpMat.length; i++) {
            if (cpgHpMat[i][col1] != null && cpgHpMat[i][col2] != null) {
                if (cpgHpMat[i][col1] == 0 && cpgHpMat[i][col2] == 0) {
                    N00++;
                } else if (cpgHpMat[i][col1] == 0 && cpgHpMat[i][col2] == 1) {
                    N01++;
                } else if (cpgHpMat[i][col1] == 1 && cpgHpMat[i][col2] == 0) {
                    N10++;
                } else if (cpgHpMat[i][col1] == 1 && cpgHpMat[i][col2] == 1) {
                    N11++;
                }
            }
        }

        if ((N00 + N01 + N10 + N11) < r2Cov) {
            return null;
        }

        /// 计算r2
        Double r2 = 0.0;
        Double pvalue = 0.0;
        Double N = N00 + N01 + N10 + N11 + 0.0;
        if(N == 0) {
            r2 = Double.NaN;
            pvalue = Double.NaN;
        }
        Double PA = (N10 + N11) / N;
        Double PB = (N01 + N11) / N;
        Double D = N11 / N - PA * PB;
        Double Num = D * D;
        Double Den = PA * (1 - PA) * PB * (1 - PB);
        if (Den == 0.0) {
            r2 = Double.NaN;
        } else {
            r2 = Num / Den;
            if (D < 0) {
                r2 = -1 * r2;
            }
        }

        // 计算pvalue
        BinomialDistribution binomialDistribution = new BinomialDistribution(N.intValue(), PA * PB);
        Double pGreater = 1 - binomialDistribution.cumulativeProbability(N11);
        Double pEqual = binomialDistribution.probability(N11);
        pvalue = pGreater + pEqual;

        r2Info.setN00(N00);
        r2Info.setN01(N01);
        r2Info.setN10(N10);
        r2Info.setN11(N11);
        r2Info.setR2(r2);
        r2Info.setPvalue(pvalue);

        return r2Info;
    }

    public R2Info getR2FromList(List<MHapInfo> mHapInfoList, List<Integer> cpgPosList, Integer cpgPos1, Integer cpgPos2, Integer r2Cov) {
        R2Info r2Info = new R2Info();
        Integer N00 = 0;
        Integer N01 = 0;
        Integer N10 = 0;
        Integer N11 = 0;
        if (cpgPos2 < cpgPos1) {
            Integer temp = cpgPos2;
            cpgPos2 = cpgPos1;
            cpgPos1 = temp;
        }

        for (int i = 0; i < mHapInfoList.size(); i++) {
            MHapInfo mHapInfo = mHapInfoList.get(i);
            if (mHapInfo.getStart() <= cpgPos1 && cpgPos2 <= mHapInfo.getEnd()) {
                Integer pos1 = indexOfList(cpgPosList, 0, cpgPosList.size() - 1, cpgPos1) - indexOfList(cpgPosList, 0, cpgPosList.size() - 1, mHapInfo.getStart());
                Integer pos2 = indexOfList(cpgPosList, 0, cpgPosList.size() - 1, cpgPos2) - indexOfList(cpgPosList, 0, cpgPosList.size() - 1, mHapInfo.getStart());
                if (mHapInfo.getCpg().charAt(pos1) == '0' && mHapInfo.getCpg().charAt(pos2) == '0') {
                    N00 += mHapInfo.getCnt();
                } else if (mHapInfo.getCpg().charAt(pos1) == '0' && mHapInfo.getCpg().charAt(pos2) == '1') {
                    N01 += mHapInfo.getCnt();
                } else if (mHapInfo.getCpg().charAt(pos1) == '1' && mHapInfo.getCpg().charAt(pos2) == '0') {
                    N10 += mHapInfo.getCnt();
                } else if (mHapInfo.getCpg().charAt(pos1) == '1' && mHapInfo.getCpg().charAt(pos2) == '1') {
                    N11 += mHapInfo.getCnt();
                }
            }
            if (mHapInfo.getStart() > cpgPos1) {
                break;
            }
        }

        if ((N00 + N01 + N10 + N11) < r2Cov) {
            return null;
        }

        /// 计算r2
        Double r2 = 0.0;
        Double pvalue = 0.0;
        Double N = N00 + N01 + N10 + N11 + 0.0;
        if(N == 0) {
            r2 = Double.NaN;
            pvalue = Double.NaN;
        }
        Double PA = (N10 + N11) / N;
        Double PB = (N01 + N11) / N;
        Double D = N11 / N - PA * PB;
        Double Num = D * D;
        Double Den = PA * (1 - PA) * PB * (1 - PB);
        if (Den == 0.0) {
            r2 = Double.NaN;
        } else {
            r2 = Num / Den;
            if (D < 0) {
                r2 = -1 * r2;
            }
        }

        // 计算pvalue
        BinomialDistribution binomialDistribution = new BinomialDistribution(N.intValue(), PA * PB);
        Double pGreater = 1 - binomialDistribution.cumulativeProbability(N11);
        Double pEqual = binomialDistribution.probability(N11);
        pvalue = pGreater + pEqual;

        r2Info.setN00(N00);
        r2Info.setN01(N01);
        r2Info.setN10(N10);
        r2Info.setN11(N11);
        r2Info.setR2(r2);
        r2Info.setPvalue(pvalue);

        return r2Info;
    }

    // 保存为文件
    public void saveAsPdf(JFreeChart chart, String outputPath, int width, int height) throws DocumentException, IOException {
        OutputStream outputStream = new BufferedOutputStream(new FileOutputStream(outputPath));
        // 设置文档大小
        Rectangle pagesize = new Rectangle(width, height);
        // 创建一个文档
        Document document = new Document(pagesize, 50, 50, 50, 50);
        // document.setPageSize(PageSize.A4); // 设置大小
        // document.setMargins(50, 50, 50, 50); // 设置边距
        // 创建writer，通过writer将文档写入磁盘
        PdfWriter pdfWriter = PdfWriter.getInstance(document, outputStream);
        // 打开文档，只有打开后才能往里面加东西
        document.open();
        // 加入统计图
        PdfContentByte pdfContentByte = pdfWriter.getDirectContent();
        PdfTemplate pdfTemplate = pdfContentByte.createTemplate(width, height);
        Graphics2D graphics2D = pdfTemplate.createGraphics(width, height, new DefaultFontMapper());
        Rectangle2D rectangle2D = new Rectangle2D.Double(0, 0, width, height);
        chart.draw(graphics2D, rectangle2D);
        graphics2D.dispose();
        pdfContentByte.addTemplate(pdfTemplate, 0, 0);
        // 关闭文档，才能输出
        document.close();
        pdfWriter.close();
    }

    public void saveAsPng(JFreeChart chart, String outputPath, int weight, int height) {
        FileOutputStream out = null;
        try {
            File outFile = new File(outputPath);
            out = new FileOutputStream(outputPath);
            // 保存为JPEG
            ChartUtils.writeChartAsJPEG(out, chart, weight, height);
            out.flush();
        } catch (FileNotFoundException e) {
            e.printStackTrace();
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException e) {
                    // do nothing
                }
            }
        }
    }

    public Double calculateMHL(List<MHapInfo> mHapInfoListMerged, Integer minK, Integer maxK) {
        Double MHL = 0.0;
        Integer maxCpgLength = 0;
        for (MHapInfo mHapInfo : mHapInfoListMerged) {
            if (minK > mHapInfo.getCpg().length()) {
                log.error("calculate MHL Error: minK is too large.");
                return 0.0;
            }
            if (maxCpgLength < mHapInfo.getCpg().length()) {
                maxCpgLength = mHapInfo.getCpg().length();
            }
        }
        if (maxK > maxCpgLength) {
            maxK = maxCpgLength;
        }

        Double temp = 0.0;
        Integer w = 0;
        String fullMethStr = "";
        for (int i = 0; i < minK; i++) {
            fullMethStr += "1";
        }
        for (Integer kmer = minK; kmer < maxK + 1; kmer++) {
            Map<String, Integer> kmerMap = new HashMap<>();
            Integer kmerNum = 0;
            Integer mKmerNum = 0;
            w += kmer;
            for (int j = 0; j < mHapInfoListMerged.size(); j++) {
                MHapInfo mHapInfo = mHapInfoListMerged.get(j);
                if (mHapInfo.getCpg().length() >= kmer) {
                    for (int k = 0; k < mHapInfo.getCpg().length() - kmer + 1; k++) {
                        String kmerStr = mHapInfo.getCpg().substring(k, k + kmer);
                        if (kmerMap.containsKey(kmerStr)) {
                            kmerMap.put(kmerStr, kmerMap.get(kmerStr) + mHapInfo.getCnt());
                        } else {
                            kmerMap.put(kmerStr, mHapInfo.getCnt());
                        }
                    }
                }
            }

            Iterator<String> iterator = kmerMap.keySet().iterator();
            while (iterator.hasNext()) {
                String key = iterator.next();
                kmerNum += kmerMap.get(key);
                if (key.substring(0, kmer).equals(fullMethStr)) {
                    mKmerNum += kmerMap.get(key);
                }
            }

            fullMethStr += "1";
            temp += kmer.doubleValue() * mKmerNum.doubleValue() / kmerNum.doubleValue();
        }
        MHL = temp / w;

        return MHL;
    }

    public Double calculateMBS(List<MHapInfo> mHapInfoListMerged, Integer K) {
        Double MBS = 0.0;
        Integer kmerNum = 0;
        Double temp1 = 0.0;
        for (int i = 0; i < mHapInfoListMerged.size(); i++) {
            MHapInfo mHapInfo = mHapInfoListMerged.get(i);
            if (mHapInfo.getCpg().length() >= K) {
                String[] cpgStrList = mHapInfo.getCpg().split("0");
                Double temp2 = 0.0;
                for (String cpg : cpgStrList) {
                    temp2 += Math.pow(cpg.length(), 2);
                }
                temp1 += temp2 / Math.pow(mHapInfo.getCpg().length(), 2) * mHapInfo.getCnt();
                kmerNum += mHapInfo.getCnt();
            }
        }
        MBS = temp1 / kmerNum.doubleValue();

        return MBS;
    }

    public Double calculateEntropy(List<MHapInfo> mHapInfoListMerged, Integer K) {
        Double Entropy = 0.0;
        Map<String, Integer> kmerMap = new HashMap<>();
        Integer kmerAll = 0;
        for (int i = 0; i < mHapInfoListMerged.size(); i++) {
            MHapInfo mHapInfo = mHapInfoListMerged.get(i);
            if (mHapInfo.getCpg().length() >= K) {
                for (int j = 0; j < mHapInfo.getCpg().length() - K + 1; j++) {
                    kmerAll += mHapInfo.getCnt();
                    String kmerStr = mHapInfo.getCpg().substring(j, j + K);
                    if (kmerMap.containsKey(kmerStr)) {
                        kmerMap.put(kmerStr, kmerMap.get(kmerStr) + mHapInfo.getCnt());
                    } else {
                        kmerMap.put(kmerStr, mHapInfo.getCnt());
                    }
                }
            }
        }

        Iterator<String> iterator = kmerMap.keySet().iterator();
        Double temp = 0.0;
        while (iterator.hasNext()) {
            Integer cnt = kmerMap.get(iterator.next());
            temp += cnt.doubleValue() / kmerAll.doubleValue() * Math.log(cnt.doubleValue() / kmerAll.doubleValue()) / Math.log(2);
        }
        Entropy = - 1 / K.doubleValue() * temp;

        return Entropy;
    }

    // calls of a read at the CpG sites of a region: the region index of its first site, its calls and
    // the number of reads with these calls
    private static class RegionCalls {
        final int offset;
        final char[] calls;
        long count;

        RegionCalls(int offset, char[] calls) {
            this.offset = offset;
            this.calls = calls;
        }
    }

    /**
     * Read-pair metrics of a region, from the calls at the CpG sites inside the region only (with or without
     * -cutReads), with every read counted cnt times:
     * FDRP and qFDRP, region versions of the per-CpG scores of Scherer et al. (2020, Nucleic Acids Res 48:e46):
     * over the read pairs that share at least one CpG site, FDRP is the fraction of pairs that differ at any
     * shared site and qFDRP the mean over these pairs of the fraction of shared sites that differ;
     * RC, CC, NRC and NCC of MeConcord (Zhang and Wang 2022, Bioinformatics 38:i307): RC is the fraction of
     * concordant call pairs among pairs of calls at the same site in two different reads, CC the same among
     * pairs of calls at two sites of the same read, and NRC = RC - (pR^2 + (1 - pR)^2), NCC = CC - (pC^2 +
     * (1 - pC)^2), with pR and pC the methylated fractions of the calls weighted as in MeConcord.
     * The definitions are those of mHapCPEL (src/ObservedMetrics.py).
     *
     * @return {FDRP, qFDRP, RC, CC, NRC, NCC}; a value is NaN when its denominator is zero
     */
    public double[] calculateReadPairMetrics(List<MHapInfo> mHapInfoList, List<Integer> cpgPosList,
                                             List<Integer> cpgPosListInRegion) {
        double[] result = new double[6];
        Arrays.fill(result, Double.NaN);
        int nCpg = cpgPosListInRegion.size();
        if (nCpg < 1) {
            return result;
        }

        // collapse the reads that have the same calls at the CpG sites of the region
        Map<String, RegionCalls> callsMap = new LinkedHashMap<>();
        for (MHapInfo mHapInfo : mHapInfoList) {
            String cut = cutReads(mHapInfo, cpgPosList, cpgPosListInRegion);
            if (cut.length() < 1) {
                continue;
            }
            int offset = Collections.binarySearch(cpgPosListInRegion,
                    Math.max(mHapInfo.getStart(), cpgPosListInRegion.get(0)));
            String key = offset + ":" + cut;
            RegionCalls regionCalls = callsMap.get(key);
            if (regionCalls == null) {
                regionCalls = new RegionCalls(offset, cut.toCharArray());
                callsMap.put(key, regionCalls);
            }
            regionCalls.count += mHapInfo.getCnt();
        }
        if (callsMap.isEmpty()) {
            return result;
        }
        List<RegionCalls> callsList = new ArrayList<>(callsMap.values());
        callsList.sort(Comparator.comparingInt(c -> c.offset));

        // MeConcord: calls per CpG site (read concordance) and per read (CpG concordance)
        long[] methylated = new long[nCpg];
        long[] unmethylated = new long[nCpg];
        long mc = 0, nc = 0, tc = 0, mpc = 0, npc = 0;
        for (RegionCalls c : callsList) {
            long m = 0;
            for (int k = 0; k < c.calls.length; k++) {
                if (c.calls[k] == '1') {
                    methylated[c.offset + k] += c.count;
                    m++;
                } else {
                    unmethylated[c.offset + k] += c.count;
                }
            }
            long len = c.calls.length;
            long u = len - m;
            mc += c.count * m * (m - 1);
            nc += c.count * u * (u - 1);
            tc += c.count * len * (len - 1);
            mpc += c.count * m * (len - 1);
            npc += c.count * u * (len - 1);
        }
        long mr = 0, nr = 0, tr = 0, mpr = 0, npr = 0;
        for (int k = 0; k < nCpg; k++) {
            long cov = methylated[k] + unmethylated[k];
            mr += methylated[k] * (methylated[k] - 1);
            nr += unmethylated[k] * (unmethylated[k] - 1);
            tr += cov * (cov - 1);
            mpr += methylated[k] * Math.max(cov - 1, 0);
            npr += unmethylated[k] * Math.max(cov - 1, 0);
        }
        double rc = ratio(mr + nr, tr);
        double cc = ratio(mc + nc, tc);
        double pR = ratio(mpr, mpr + npr);
        double pC = ratio(mpc, mpc + npc);

        // FDRP and qFDRP: read pairs that share at least one CpG site; the discordant sites of the pairs
        // are summed by the number of shared sites, so that qFDRP does not depend on the order of the pairs
        long validPairs = 0;
        long discordantPairs = 0;
        long[] discordantByShared = new long[nCpg + 1];
        for (int i = 0; i < callsList.size(); i++) {
            RegionCalls a = callsList.get(i);
            int endA = a.offset + a.calls.length;
            validPairs += a.count * (a.count - 1) / 2; // identical calls: concordant
            for (int j = i + 1; j < callsList.size(); j++) {
                RegionCalls b = callsList.get(j);
                if (b.offset >= endA) {
                    break; // sorted by offset: no later read shares a site with read a
                }
                int shared = Math.min(endA, b.offset + b.calls.length) - b.offset;
                int shift = b.offset - a.offset;
                int discordant = 0;
                for (int k = 0; k < shared; k++) {
                    if (a.calls[shift + k] != b.calls[k]) {
                        discordant++;
                    }
                }
                long weight = a.count * b.count;
                validPairs += weight;
                if (discordant > 0) {
                    discordantPairs += weight;
                    discordantByShared[shared] += weight * discordant;
                }
            }
        }
        double qSum = 0.0;
        for (int h = 1; h <= nCpg; h++) {
            if (discordantByShared[h] > 0) {
                qSum += (double) discordantByShared[h] / h;
            }
        }

        result[0] = ratio(discordantPairs, validPairs);
        result[1] = validPairs > 0 ? qSum / validPairs : Double.NaN;
        result[2] = rc;
        result[3] = cc;
        result[4] = rc - (pR * pR + (1 - pR) * (1 - pR));
        result[5] = cc - (pC * pC + (1 - pC) * (1 - pC));
        return result;
    }

    private static double ratio(long numerator, long denominator) {
        return denominator > 0 ? (double) numerator / denominator : Double.NaN;
    }



    public boolean isNumeric(String str){
        for (int i = str.length(); --i>=0 ;){
            if (!Character.isDigit(str.charAt(i))){
                return false;
            }
        }
        return true;
    }

    public Integer indexOfList(List<Integer> list, Integer start, Integer end, Integer findValue) {
        if(start <= end){
            Integer middle = (start + end) / 2;
            Integer middleValue = list.get(middle);//中间值
            if (findValue.equals(middleValue)) {
                //查找值等于中间值直接返回
                return  middle;
            } else if (findValue < middleValue) {
                //小于中间值，在中间值之前的数据中查找
                return indexOfList(list, start, middle - 1, findValue);
            } else {
                //大于中间值，在中间值之后的数据中查找
                return indexOfList(list, middle + 1, end, findValue);
            }
        }
        return -1;
    }

    public Map<Integer, List<Integer>> getMhapIndexMapToCpg(List<MHapInfo> mHapInfoList, List<Integer> cpgPosListInRegion) throws Exception {
        TreeMap<Integer, List<Integer>> mHapIndexMapToCpg = new TreeMap<>();

        Integer cpgStartIndex = 0;
        Integer cpgEndIndex = 0;
        long totalCnt = mHapInfoList.size();
        for (Integer i = 0; i < mHapInfoList.size(); i++) {
//            if (i % (totalCnt / 100) == 0) {
//                int percent = (int) Math.round(Double.valueOf(i) * 100 / totalCnt);
//                log.info("getMhapIndexMapToCpg complete " + percent + "%.");
//            }
            MHapInfo mHapInfo = mHapInfoList.get(i);
            // get the cpg postions in mhap line
            while (cpgStartIndex < cpgPosListInRegion.size() - 1 && mHapInfo.getStart() > cpgPosListInRegion.get(cpgStartIndex)) {
                cpgStartIndex++;
            }
            cpgEndIndex = cpgStartIndex;
            while (cpgEndIndex < cpgPosListInRegion.size() - 1 && cpgPosListInRegion.get(cpgEndIndex) < mHapInfo.getEnd()) {
                cpgEndIndex++;
            }
            if (cpgPosListInRegion.get(cpgEndIndex) > mHapInfo.getEnd()) {
                cpgEndIndex--;
            }

            for (int j = cpgStartIndex; j <= cpgEndIndex; j++) {
                List<Integer> mHapIndexInMap = mHapIndexMapToCpg.get(cpgPosListInRegion.get(j));
                if (mHapIndexInMap != null && mHapIndexInMap.size() > 0) {
                    mHapIndexInMap.add(i);
                } else {
                    mHapIndexInMap = new ArrayList<>();
                    mHapIndexInMap.add(i);
                }
                mHapIndexMapToCpg.put(cpgPosListInRegion.get(j), mHapIndexInMap);
            }

        }

        return mHapIndexMapToCpg;
    }

    public List<MHapInfo> getMHapListFromIndex(List<MHapInfo> mHapInfoList, List<Integer> mHapListMapToCpg) {
        List<MHapInfo> mHapListFromIndex = new ArrayList<>();
        if (mHapListMapToCpg == null || mHapListMapToCpg.size() < 1) {
            return mHapListFromIndex;
        }
        for (Integer index : mHapListMapToCpg) {
            mHapListFromIndex.add(mHapInfoList.get(index));
        }
        return mHapListFromIndex;
    }

    public R2Info getR2FromMap(List<MHapInfo> mHapList1, List<Integer> cpgPosList, Integer cpgPos1, Integer cpgPos2, Integer r2Cov) {
        R2Info r2Info = new R2Info();
        Integer N00 = 0;
        Integer N01 = 0;
        Integer N10 = 0;
        Integer N11 = 0;
        if (cpgPos2 < cpgPos1) {
            Integer temp = cpgPos2;
            cpgPos2 = cpgPos1;
            cpgPos1 = temp;
        }

        if (mHapList1 == null || mHapList1.size() < 1) {
            return null;
        }

        List<MHapInfo> mHapListIn2CpgPos = new ArrayList<>();
        for (MHapInfo mHapInfo : mHapList1) {
            if (mHapInfo.getEnd() >= cpgPos2) {
                mHapListIn2CpgPos.add(mHapInfo);
            }
        }

        for (int i = 0; i < mHapListIn2CpgPos.size(); i++) {
            MHapInfo mHapInfo = mHapListIn2CpgPos.get(i);
            Integer pos1 = indexOfList(cpgPosList, 0, cpgPosList.size() - 1, cpgPos1) - indexOfList(cpgPosList, 0, cpgPosList.size() - 1, mHapInfo.getStart());
            Integer pos2 = indexOfList(cpgPosList, 0, cpgPosList.size() - 1, cpgPos2) - indexOfList(cpgPosList, 0, cpgPosList.size() - 1, mHapInfo.getStart());
            if (mHapInfo.getCpg().charAt(pos1) == '0' && mHapInfo.getCpg().charAt(pos2) == '0') {
                N00 += mHapInfo.getCnt();
            } else if (mHapInfo.getCpg().charAt(pos1) == '0' && mHapInfo.getCpg().charAt(pos2) == '1') {
                N01 += mHapInfo.getCnt();
            } else if (mHapInfo.getCpg().charAt(pos1) == '1' && mHapInfo.getCpg().charAt(pos2) == '0') {
                N10 += mHapInfo.getCnt();
            } else if (mHapInfo.getCpg().charAt(pos1) == '1' && mHapInfo.getCpg().charAt(pos2) == '1') {
                N11 += mHapInfo.getCnt();
            }
            if (mHapInfo.getStart() > cpgPos1) {
                break;
            }
        }

        if ((N00 + N01 + N10 + N11) < r2Cov) {
            return null;
        }

        /// 计算r2
        Double r2 = 0.0;
        Double pvalue = 0.0;
        Double N = N00 + N01 + N10 + N11 + 0.0;
        if(N == 0) {
            r2 = Double.NaN;
            pvalue = Double.NaN;
        }
        Double PA = (N10 + N11) / N;
        Double PB = (N01 + N11) / N;
        Double D = N11 / N - PA * PB;
        Double Num = D * D;
        Double Den = PA * (1 - PA) * PB * (1 - PB);
        if (Den == 0.0) {
            r2 = Double.NaN;
        } else {
            r2 = Num / Den;
            if (D < 0) {
                r2 = -1 * r2;
            }
        }

        // 计算pvalue
        BinomialDistribution binomialDistribution = new BinomialDistribution(N.intValue(), PA * PB);
        Double pGreater = 1 - binomialDistribution.cumulativeProbability(N11);
        Double pEqual = binomialDistribution.probability(N11);
        pvalue = pGreater + pEqual;

        r2Info.setN00(N00);
        r2Info.setN01(N01);
        r2Info.setN10(N10);
        r2Info.setN11(N11);
        r2Info.setR2(r2);
        r2Info.setPvalue(pvalue);

        return r2Info;
    }

}
